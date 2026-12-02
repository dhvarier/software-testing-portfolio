package de.campusshop.dispatch.controller;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks the error contract from Appendix E of the spec (status AND errorCode),
 */
@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ErrorContractAndApiTest {

    @Autowired
    private MockMvc mvc;

    private static String manifest(String manifestNo, String carrierId, String dispatchDate, String parcels) {
        return """
                {"manifestNo":"%s","carrier":{"carrierId":"%s","name":"Campus Couriers","contactEmail":"ops@campus-couriers.example"},
                 "dispatchDate":"%s","originWarehouse":"EDI-01","parcels":%s}
                """.formatted(manifestNo, carrierId, dispatchDate, parcels);
    }

    private static String validManifest() {
        return manifest(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "2026-11-20",
                "[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5}]");
    }

    private static String withParcels(String parcels) {
        return manifest(UUID.randomUUID().toString(), UUID.randomUUID().toString(), "2026-11-20", parcels);
    }

    private ResultActions postManifest(String body) throws Exception {
        return mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void expectError(ResultActions result, int status, String errorCode) throws Exception {
        result.andExpect(status().is(status))
                .andExpect(jsonPath("$.errorCode").value(errorCode))
                .andExpect(jsonPath("$.path").exists())
                .andExpect(jsonPath("$.occurredAt").exists());
    }

    // ---- MALFORMED_MANIFEST ----

    @Test
    void truncatedJsonIsMalformed() throws Exception {
        expectError(postManifest("{ \"manifestNo\": \"x\", \"parcels\": [ { \"tariffCode\": \"TRF-1\", "),
                400, "MALFORMED_MANIFEST");
    }

    @Test
    void emptyBodyIsMalformed() throws Exception {
        expectError(postManifest(""), 400, "MALFORMED_MANIFEST");
    }

    // ---- VALIDATION_FAILED through Bean Validation ----

    @Test
    void missingCarrierIdFailsValidation() throws Exception {
        String body = validManifest().replaceFirst("\"carrierId\":\"[^\"]*\",", "");
        expectError(postManifest(body), 400, "VALIDATION_FAILED");
        postManifest(body).andExpect(jsonPath("$.violations", hasItem(containsString("carrier.carrierId"))));
    }

    @Test
    void invalidEmailFailsValidation() throws Exception {
        String body = validManifest().replace("ops@campus-couriers.example", "not-an-email");
        expectError(postManifest(body), 400, "VALIDATION_FAILED");
        postManifest(body).andExpect(jsonPath("$.violations", hasItem(containsString("carrier.contactEmail"))));
    }

    @Test
    void missingDispatchDateFailsValidation() throws Exception {
        String body = validManifest().replace("\"dispatchDate\":\"2026-11-20\",", "");
        expectError(postManifest(body), 400, "VALIDATION_FAILED");
        postManifest(body).andExpect(jsonPath("$.violations", hasItem(containsString("dispatchDate"))));
    }

    @Test
    void emptyParcelListFailsValidation() throws Exception {
        expectError(postManifest(withParcels("[]")), 400, "VALIDATION_FAILED");
    }

    @Test
    void blankTariffCodeFailsValidation() throws Exception {
        expectError(postManifest(withParcels("[{\"tariffCode\":\" \",\"weightKg\":1}]")), 400, "VALIDATION_FAILED");
    }

    @Test
    void zeroWeightFailsValidation() throws Exception {
        expectError(postManifest(withParcels("[{\"tariffCode\":\"TRF-1\",\"weightKg\":0}]")), 400, "VALIDATION_FAILED");
    }

    @Test
    void negativeWeightFailsValidation() throws Exception {
        expectError(postManifest(withParcels("[{\"tariffCode\":\"TRF-1\",\"weightKg\":-1}]")), 400, "VALIDATION_FAILED");
    }

    @Test
    void smallestPositiveWeightIsAccepted() throws Exception {
        postManifest(withParcels("[{\"tariffCode\":\"TRF-1\",\"weightKg\":0.001}]")).andExpect(status().isCreated());
    }

    // ---- VALIDATION_FAILED through the Jackson wrong-type path ----

    @Test
    void impossibleDateIsAWrongTypeValidationFailure() throws Exception {
        String body = validManifest().replace("2026-11-20", "2026-13-45");
        expectError(postManifest(body), 400, "VALIDATION_FAILED");
        postManifest(body).andExpect(jsonPath("$.violations[0]", containsString("dispatchDate")));
    }

    @Test
    void textWeightIsAWrongTypeValidationFailure() throws Exception {
        String body = withParcels("[{\"tariffCode\":\"TRF-1\",\"weightKg\":\"heavy\"}]");
        expectError(postManifest(body), 400, "VALIDATION_FAILED");
        postManifest(body).andExpect(jsonPath("$.violations[0]", containsString("weightKg")));
    }

    // ---- DUPLICATE_MANIFEST and SHIPMENT_NOT_FOUND ----

    @Test
    void secondRegistrationOfTheSameManifestIsADuplicate() throws Exception {
        String body = validManifest();
        postManifest(body).andExpect(status().isCreated());
        expectError(postManifest(body), 409, "DUPLICATE_MANIFEST");
    }

    @Test
    void unknownRefIsNotFoundOnEveryEndpoint() throws Exception {
        String ref = "00000000-0000-4000-8000-000000000000";
        expectError(mvc.perform(get("/shipments/{ref}", ref)), 404, "SHIPMENT_NOT_FOUND");
        expectError(mvc.perform(get("/shipments/{ref}/manifest", ref)), 404, "SHIPMENT_NOT_FOUND");
        expectError(mvc.perform(delete("/shipments/{ref}", ref)), 404, "SHIPMENT_NOT_FOUND");
    }

    // ---- requests rejected by Spring before a controller runs (not in Appendix E) ----

    @Test
    void wrongMediaTypeIsRejectedWithAProblemReport() throws Exception {
        expectError(mvc.perform(post("/dispatch/manifests").contentType(MediaType.TEXT_PLAIN).content(validManifest())),
                415, "REQUEST_REJECTED");
    }

    @Test
    void unknownPathIsRejectedWithAProblemReport() throws Exception {
        expectError(mvc.perform(get("/no/such/path")), 404, "REQUEST_REJECTED");
    }

    // ---- behaviour of successful requests ----

    @Test
    void archivedManifestIsByteForByteIdenticalToTheRequest() throws Exception {
        String body = """
                {  "manifestNo" : "%s",
                   "carrier" : { "carrierId" : "%s", "name" : "Campus Couriers", "contactEmail" : "ops@campus-couriers.example" },
                   "dispatchDate" : "2026-11-20",
                   "parcels" : [ { "tariffCode" : "TRF-1", "weightKg" : 2.50 } ],
                   "carrierInternalNotes" : { "driver" : "Ana", "codes" : [ 1, 2, 3 ] }
                }
                """.formatted(UUID.randomUUID(), UUID.randomUUID());
        byte[] sent = body.getBytes(StandardCharsets.UTF_8);

        String response = mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(sent))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String ref = JsonPath.read(response, "$.shipmentRef");
        byte[] archived = mvc.perform(get("/shipments/{ref}/manifest", ref))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        assertThat(archived).isEqualTo(sent);
    }

    @Test
    void unknownTariffCodeLeavesParcelUnratedAndOutOfTheTotal() throws Exception {
        String body = withParcels("[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5},{\"tariffCode\":\"TRF-9999\",\"weightKg\":1.0}]");

        postManifest(body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.parcels[0].parcelNo").value(1))
                .andExpect(jsonPath("$.parcels[0].rating").value("RATED"))
                .andExpect(jsonPath("$.parcels[1].parcelNo").value(2))
                .andExpect(jsonPath("$.parcels[1].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[1].charge").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].baseFee").value(nullValue()));
    }

    @Test
    void carrierShipmentsAreListedOldestFirst() throws Exception {
        String carrierId = UUID.randomUUID().toString();
        for (String date : List.of("2026-11-22", "2026-11-20", "2026-11-21")) {
            postManifest(manifest(UUID.randomUUID().toString(), carrierId, date,
                    "[{\"tariffCode\":\"TRF-1\",\"weightKg\":1}]")).andExpect(status().isCreated());
        }

        String listing = mvc.perform(get("/carriers/{id}/shipments", carrierId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> dates = JsonPath.read(listing, "$[*].dispatchDate");

        assertThat(dates).containsExactly("2026-11-20", "2026-11-21", "2026-11-22");
    }
}
