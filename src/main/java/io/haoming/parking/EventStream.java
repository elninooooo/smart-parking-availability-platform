package io.haoming.parking;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
import static io.haoming.parking.Models.*;

@Component
@ConditionalOnProperty(name="parking.streaming", havingValue="true")
class EventStream {
    private static final Logger LOG = LoggerFactory.getLogger(EventStream.class);
    private static final String SENSORS = "parking.readings.v1";
    private static final String SNAPSHOTS = "parking.availability.v1";
    private final ParkingService parking;
    private final JdbcTemplate db;
    private final KafkaTemplate<String,String> kafka;
    private final StringRedisTemplate cache;
    private final ObjectMapper json;

    EventStream(ParkingService parking, JdbcTemplate db, KafkaTemplate<String,String> kafka,
                StringRedisTemplate cache, ObjectMapper json) {
        this.parking=parking;
        this.db=db;
        this.kafka=kafka;
        this.cache=cache;
        this.json=json;
    }

    @Bean
    static NewTopic readings() { return TopicBuilder.name(SENSORS).partitions(4).replicas(1).build(); }
    @Bean
    static NewTopic snapshots() { return TopicBuilder.name(SNAPSHOTS).partitions(4).replicas(1).build(); }

    void submit(Reading reading) {
        try {
            kafka.send(SENSORS, Integer.toString(reading.sensorId()), json.writeValueAsString(reading))
                 .get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Reading not acknowledged. Retry with the same sequence.");
        }
    }

    @KafkaListener(topics=SENSORS)
    public void consume(String payload) throws Exception {
        parking.apply(json.readValue(payload, Reading.class));
    }

    // A dirty bit and revision form a coalescing outbox. Only committed changes are visible.
    // If a writer races with delivery, the conditional update leaves the new revision pending.
    @Scheduled(fixedDelay=300)
    public void relay() {
        for (int id: db.queryForList("SELECT id FROM lots WHERE pending=TRUE", Integer.class)) {
            try {
                Lot lot = parking.snapshot(id);
                kafka.send(SNAPSHOTS, Integer.toString(id), json.writeValueAsString(lot))
                     .get(10, TimeUnit.SECONDS);
                db.update("UPDATE lots SET pending=FALSE WHERE id=? AND revision=?", id,lot.revision());
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                LOG.warn("Snapshot delivery pending for lot {}",id,e);
                return;
            }
        }
    }

    private static String key(int id) { return "parking:v1:lot:" + id; }

    // Reject out-of-order snapshots, even when multiple replicas publish the same lot.
    private static final DefaultRedisScript<Long> STORE = new DefaultRedisScript<>("""
        local old = redis.call('GET', KEYS[1])
        if old and cjson.decode(old).revision > tonumber(ARGV[1]) then return 0 end
        redis.call('SET', KEYS[1], ARGV[2], 'EX', 30)
        return 1
        """,Long.class);

    @KafkaListener(topics=SNAPSHOTS)
    public void project(String payload) throws Exception {
        Lot event = json.readValue(payload,Lot.class);
        // Read current truth so replay after cache expiration cannot install historic data.
        refresh(parking.snapshot(event.id()));
    }

    private void refresh(Lot lot) throws Exception {
        cache.execute(STORE,List.of(key(lot.id())),Long.toString(lot.revision()),json.writeValueAsString(lot));
    }

    Optional<Lot> cached(int id) {
        try {
            String value = cache.opsForValue().get(key(id));
            if (value!=null) return Optional.of(json.readValue(value,Lot.class));
            refresh(parking.snapshot(id));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOG.warn("Redis unavailable, using database for lot {}",id);
        }
        return Optional.empty();
    }
}
