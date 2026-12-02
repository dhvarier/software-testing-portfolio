package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.SimulationTariffClient;
import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.InMemoryManifestArchive;
import de.campusshop.dispatch.repository.InMemoryShipmentRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * not a pass or fail test. The duplicate check queries for the manifestNo and only
 * writes later, after pricing, so two identical manifests arriving together could both pass the
 * check. This sends the same manifest from two threads released at the same moment, repeated many
 * times, and counts how often both registrations are accepted. Each tariff lookup is slowed to the
 * mean measured on 1 December (15.2 ms for 10 lookups, so about 1.5 ms each).
 *
 * The counts show that the race happens in this setup. They do not show how often it would happen
 * with real traffic, which depends on how close together identical manifests arrive.
 */
@Tag("experiment")
class DuplicateRaceExperimentTest {

    private static final int TRIALS = 200;
    private static final int PARCELS = 10;
    private static final long LOOKUP_DELAY_MICROS = 1_500;

    /** Simulated tariffs, with each lookup delayed to match the measured lookup time. */
    private static final class DelayedTariffClient implements TariffClient {
        private final SimulationTariffClient delegate = new SimulationTariffClient();

        @Override
        public Optional<Tariff> findTariff(String tariffCode) {
            long until = System.nanoTime() + LOOKUP_DELAY_MICROS * 1_000;
            while (System.nanoTime() < until) {
                Thread.onSpinWait();
            }
            return delegate.findTariff(tariffCode);
        }
    }

    private static DispatchManifest manifest(String manifestNo) {
        List<ParcelDto> parcels = new ArrayList<>();
        for (int i = 1; i <= PARCELS; i++) {
            parcels.add(new ParcelDto("TRF-" + i, new BigDecimal(i + ".5")));
        }
        return new DispatchManifest(manifestNo,
                new CarrierDto("7d3f6c2a-1b4e-4c8a-9f10-2a6b5c4d3e21", "Measure Carrier", "ops@example.com"), LocalDate.parse("2026-12-01"), "EDI-1", parcels);
    }

    @Test
    void countHowOftenConcurrentDuplicatesAreBothAccepted() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int bothAccepted = 0;
        int oneAccepted = 0;
        try {
            for (int trial = 0; trial < TRIALS; trial++) {
                ShipmentRegistrationService service = new ShipmentRegistrationService(
                        new InMemoryShipmentRepository(), new InMemoryManifestArchive(), new DelayedTariffClient(), new ChargeCalculator(), new ManifestMapper(), Clock.systemUTC());
                DispatchManifest manifest = manifest(UUID.randomUUID().toString());
                byte[] raw = ("{\"manifestNo\":\"" + manifest.manifestNo() + "\"}").getBytes(StandardCharsets.UTF_8);
                CountDownLatch start = new CountDownLatch(1);

                List<Future<Boolean>> results = new ArrayList<>();
                for (int t = 0; t < 2; t++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        try {
                            service.register(manifest, raw);
                            return true;
                        } catch (DuplicateManifestException e) {return false;
                        }
                    }));
                }
                start.countDown();
                int accepted = 0;
                for (Future<Boolean> result : results) {
                    if (result.get(30, TimeUnit.SECONDS)) {
                        accepted++;
                    }
                }
                if (accepted == 2) {
                    bothAccepted++;
                }else if(accepted == 1){
                    oneAccepted++;
                }
            }
        } finally {
            pool.shutdownNow();
        }

        String line = String.format(
                "RACE RESULT trials=%d parcels=%d lookupDelayMicros=%d bothAccepted=%d oneAccepted=%d", TRIALS, PARCELS, LOOKUP_DELAY_MICROS, bothAccepted, oneAccepted);
        System.out.println(line);

        write(line);
    }

    private static void write(String line) throws IOException {
        Path out = Path.of("target", "experiments", "duplicate-race.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, line + System.lineSeparator());
    }
}