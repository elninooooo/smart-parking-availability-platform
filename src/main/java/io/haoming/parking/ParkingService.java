package io.haoming.parking;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static io.haoming.parking.Models.*;

@Service
public class ParkingService {
    private final JdbcTemplate db;

    ParkingService(JdbcTemplate db) { this.db = db; }

    private static final String SNAPSHOT = """
        SELECT l.id, l.name, l.district, l.revision,
        (SELECT COUNT(*) FROM sensors WHERE lot_id=l.id) AS capacity,
        (SELECT COUNT(*) FROM sensors WHERE lot_id=l.id AND occupied=TRUE) AS taken,
        (SELECT COUNT(*) FROM bookings WHERE lot_id=l.id AND active_driver IS NOT NULL) AS held
        FROM lots l WHERE l.id=?
        """;

    Lot snapshot(int id) {
        return db.query(SNAPSHOT, (rs, row) -> {
            int capacity = rs.getInt("capacity"), taken = rs.getInt("taken"), held = rs.getInt("held");
            return new Lot(id, rs.getString("name"), rs.getString("district"), capacity, taken,
                    held, Math.max(0, capacity - taken - held), rs.getLong("revision"));
        }, id).stream().findFirst().orElseThrow(() -> missing("Lot"));
    }

    List<Lot> search(String query) {
        String term = query.strip().toLowerCase(Locale.ROOT);
        return db.queryForList("SELECT id FROM lots ORDER BY id", Integer.class).stream()
                .map(this::snapshot)
                .filter(l -> (l.name()+" "+l.district()).toLowerCase(Locale.ROOT).contains(term)).toList();
    }

    List<Sensor> sensors() {
        return db.query("SELECT id,lot_id,occupied,seq FROM sensors ORDER BY id",
                (rs,row) -> new Sensor(rs.getInt(1),rs.getInt(2),rs.getBoolean(3),rs.getLong(4)));
    }

    int sensorLot(int id) {
        return db.queryForList("SELECT lot_id FROM sensors WHERE id=?", Integer.class, id)
                .stream().findFirst().orElseThrow(() -> missing("Sensor"));
    }

    List<Booking> active(UUID driver) {
        return db.query("SELECT id, lot_id FROM bookings WHERE active_driver=?",
                (rs, row) -> new Booking(rs.getString(1),rs.getInt(2),"ACTIVE"), driver.toString());
    }

    private ResponseStatusException missing(String entity) {
        return new ResponseStatusException(NOT_FOUND, entity + " not found");
    }

    // Every write takes the same per-lot lock. Redis is never consulted to allocate capacity.
    private void lock(int id) {
        if (db.queryForList("SELECT id FROM lots WHERE id=? FOR UPDATE", Integer.class, id).isEmpty())
            throw missing("Lot");
    }

    private void changed(int id) {
        db.update("UPDATE lots SET revision=revision+1, pending=TRUE WHERE id=?", id);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Booking reserve(Request request) {
        int lot = request.lotId();
        lock(lot);
        String driver = request.driverId().toString();
        if (!db.queryForList("SELECT id FROM bookings WHERE lot_id=? AND active_driver=?", lot, driver).isEmpty())
            throw new ResponseStatusException(CONFLICT, "You already have a reservation here");
        if (snapshot(lot).available()==0) throw new ResponseStatusException(CONFLICT, "Lot is full");
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO bookings(id,lot_id,driver,active_driver) VALUES(?,?,?,?)", id,lot,driver,driver);
        changed(lot);
        return new Booking(id,lot,"ACTIVE");
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public void cancel(UUID id, UUID driver) {
        var lot = db.queryForList("SELECT lot_id FROM bookings WHERE id=? AND driver=?", Integer.class,
                id.toString(),driver.toString()).stream().findFirst().orElseThrow(() -> missing("Reservation"));
        lock(lot);
        int count = db.update("""
            UPDATE bookings SET active_driver=NULL,cancelled_at=CURRENT_TIMESTAMP
            WHERE id=? AND active_driver IS NOT NULL
            """, id.toString());
        if (count>0) changed(lot);
    }

    @Transactional
    public boolean apply(Reading r) {
        int lot = sensorLot(r.sensorId());
        lock(lot);
        int n = db.update("UPDATE sensors SET occupied=?,seq=? WHERE id=? AND seq<?",
                r.occupied(), r.sequence(), r.sensorId(), r.sequence());
        if (n>0) changed(lot);
        return n>0;
    }
}
