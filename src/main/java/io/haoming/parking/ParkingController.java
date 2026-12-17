package io.haoming.parking;

import java.util.*;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static io.haoming.parking.Models.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class ParkingController {
    private final ParkingService parking;
    private final Optional<EventStream> stream;
    private final String key;

    ParkingController(ParkingService parking, Optional<EventStream> stream,
                      @Value("${parking.sensor-key}") String key) {
        this.parking = parking;
        this.stream = stream;
        this.key = key;
        if (stream.isPresent() && key.isBlank()) throw new IllegalArgumentException("SENSOR_KEY is required");
    }

    @GetMapping("/lots")
    List<Lot> search(@RequestParam(defaultValue="") String q) { return parking.search(q); }

    @GetMapping("/lots/{id}/availability")
    ResponseEntity<Lot> availability(@PathVariable int id) {
        Optional<Lot> cached = stream.flatMap(bus -> bus.cached(id));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Availability-Source", cached.isPresent() ? "redis" : "database")
                .body(cached.orElseGet(() -> parking.snapshot(id)));
    }

    @GetMapping("/reservations")
    ResponseEntity<List<Booking>> active(@RequestHeader("X-Driver-Id") UUID driver) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(parking.active(driver));
    }

    @PostMapping("/reservations")
    @ResponseStatus(CREATED)
    Booking reserve(@RequestBody @Valid Request request) { return parking.reserve(request); }

    @DeleteMapping("/reservations/{id}")
    @ResponseStatus(NO_CONTENT)
    void cancel(@PathVariable UUID id, @RequestHeader("X-Driver-Id") UUID driver) {
        parking.cancel(id, driver);
    }

    @GetMapping("/sensors")
    List<Sensor> sensors() { return parking.sensors(); }

    @PutMapping("/sensors/{id}")
    ResponseEntity<?> update(@PathVariable int id, @RequestBody @Valid Update update,
                             @RequestHeader(value="X-Sensor-Key", defaultValue="") String supplied) {
        if (!key.isBlank() && !key.equals(supplied))
            throw new ResponseStatusException(FORBIDDEN, "Invalid sensor key");
        parking.sensorLot(id);
        Reading r = new Reading(id,update.occupied(),update.sequence());
        if (stream.isPresent()) {
            stream.get().submit(r);
            return ResponseEntity.accepted().body(Map.of("queued", true));
        }
        return ResponseEntity.ok(Map.of("applied",parking.apply(r)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> error(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message",e.getReason()));
    }
}
