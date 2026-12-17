package io.haoming.parking;

import jakarta.validation.constraints.*;

final class Models {
    private Models() {}
    record Lot(int id, String name, String district, int capacity, int occupied, int reserved,
               int available, long revision) {}
    record Sensor(int id, int lotId, boolean occupied, long sequence) {}
    record Update(@NotNull Boolean occupied, @NotNull @Positive Long sequence) {}
    record Reading(int sensorId, boolean occupied, long sequence) {}
    record Request(@NotNull @Positive Integer lotId, @NotNull java.util.UUID driverId) {}
    record Booking(String id, int lotId, String status) {}
}
