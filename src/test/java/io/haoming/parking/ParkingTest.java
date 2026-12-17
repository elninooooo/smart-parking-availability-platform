package io.haoming.parking;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static io.haoming.parking.Models.*;

@SpringBootTest
@AutoConfigureMockMvc
class ParkingTest {
    @Autowired MockMvc api;
    @Autowired ParkingService service;

    @Test void searchesByDistrict() throws Exception {
        api.perform(get("/api/lots?q=WaterFRONT")).andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(1));
        assertEquals(40,service.sensors().size());
    }

    @Test void rejectsInvalidRequests() throws Exception {
        api.perform(post("/api/reservations").contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
        api.perform(get("/api/lots/999/availability")).andExpect(status().isNotFound());
        api.perform(put("/api/sensors/2").contentType("application/json")
            .content("{\"occupied\":false,\"sequence\":0}")).andExpect(status().isBadRequest());
    }

    @Test void duplicateAndStaleReadingsCannotUndoNewerState() {
        Lot initial = service.snapshot(1);
        assertTrue(service.apply(new Reading(1,false,20)));
        assertFalse(service.apply(new Reading(1,true,19)));
        assertFalse(service.apply(new Reading(1,true,20)));
        assertEquals(initial.available()+1,service.snapshot(1).available());
        assertEquals(initial.revision()+1,service.snapshot(1).revision());
    }

    @Test void cancellationIsIdempotentAndChecksOwner() throws Exception {
        UUID driver = UUID.randomUUID();
        String request = "{\"lotId\":2,\"driverId\":\"" + driver + "\"}";
        String result = api.perform(post("/api/reservations").contentType("application/json").content(request))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String path = "/api/reservations/" + new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(result).get("id").asText();
        api.perform(post("/api/reservations").contentType("application/json").content(request))
                .andExpect(status().isConflict());
        api.perform(delete(path).header("X-Driver-Id",UUID.randomUUID())).andExpect(status().isNotFound());
        assertEquals(1,service.snapshot(2).reserved());
        for(int i=0;i<2;i++)
            api.perform(delete(path).header("X-Driver-Id",driver)).andExpect(status().isNoContent());
        assertEquals(0,service.snapshot(2).reserved());
        assertNotNull(service.reserve(new Request(2,driver)));
    }

    @Test void concurrentRequestsForLastSpotHaveOneWinner() throws Exception {
        assertEquals(1,service.snapshot(4).available());
        var pool = Executors.newFixedThreadPool(12);
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<Integer>>();
        try {
            for (int i=0;i<12;i++) results.add(pool.submit(() -> {
                start.await();
                try {
                    service.reserve(new Request(4,UUID.randomUUID()));
                    return 1;
                } catch (ResponseStatusException e) {
                    assertEquals(409,e.getStatusCode().value());
                    return 0;
                }
            }));
            start.countDown();
            int winners=0;
            for (var result:results) winners+=result.get(12,TimeUnit.SECONDS);
            assertEquals(1,winners);
            assertEquals(0,service.snapshot(4).available());
        } finally {pool.shutdownNow();}
    }
}
