package de.campusshop.dispatch.controller;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.http.MediaType;

/**
 * Drives the whole API in-process with the {@code inmemory} profile (in-memory S3 and DynamoDB
 * replacements) and simulated tariffs, so no Docker is needed.
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
    private static String manifest(String manifestNo, String carrierId) {

        return """
                {"manifestNo":"%s","carrier":{"carrierId":"%s","name":"DHL","contactEmail":"test@gmail.com"},
                 "dispatchDate":"2026-11-20","originWarehouse":"EDI-01",
                 "parcels":[{"tariffCode":"TRF-1","weightKg":2.5},{"tariffCode":"TRF-2","weightKg":0.8}],
                 "carrierInternalNotes":"preserved"}
                """.formatted(manifestNo, carrierId);
    }

    @Test
    void registerReadListAndDelete() throws Exception {
        String carrierId = UUID.randomUUID().toString();

        String response = mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(manifest(UUID.randomUUID().toString(), carrierId)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String ref = JsonPath.read(response, "$.shipmentRef");
        mvc.perform(get("/shipments/{ref}", ref)).andExpect(status().isOk());
        mvc.perform(get("/shipments/{ref}/manifest", ref)).andExpect(content().string(containsString("carrierInternalNotes")));
        mvc.perform(get("/carriers/{id}/shipments", carrierId)).andExpect(jsonPath("$[0].shipmentRef").value(ref));
        mvc.perform(delete("/shipments/{ref}", ref)).andExpect(status().isNoContent());
        mvc.perform(get("/shipments/{ref}", ref)).andExpect(status().isNotFound());

        // : POST /dispatch/manifests (201), then GET /shipments/{ref}, GET /shipments/{ref}/manifest,
        //       GET /carriers/{carrierId}/shipments and DELETE /shipments/{ref}; finally expect 404

    }

    @Test
    void invalidManifestsAreRejected() throws Exception {
        String carrierId = UUID.randomUUID().toString();
        // O: missing carrier.carrierId, invalid contactEmail, empty parcels, weightKg <= 0 -> 400
        String valid = manifest(UUID.randomUUID().toString(), carrierId);
        String missingCarrierID = valid.replace("\"carrierId\":\"" + carrierId + "\",", "");
        String badEmail = valid.replace("test@gmail.com", "notEmail");
        String emptyParcels = valid.replace("[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5},{\"tariffCode\":\"TRF-2\",\"weightKg\":0.8}]", "[]");
        String zero = valid.replace("\"weightKg\":2.5", "\"weightKg\":0");
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(missingCarrierID)).andExpect(status().isBadRequest());
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(badEmail)).andExpect(status().isBadRequest());
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(emptyParcels)).andExpect(status().isBadRequest());
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(zero)).andExpect(status().isBadRequest());
    }

    @Test
    void duplicateManifestIsAConflict() throws Exception {
        String valid = manifest(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(valid)).andExpect(status().isCreated());
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(valid)).andExpect(status().isConflict());
    }
}
