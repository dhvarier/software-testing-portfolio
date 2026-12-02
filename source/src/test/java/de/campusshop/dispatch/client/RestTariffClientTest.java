package de.campusshop.dispatch.client;

import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Integration tests for RestTariffClient at the HTTP level. MockRestServiceServer plays the tariff
 * service and returns each kind of answer, including failures, so we can check that every failure
 * becomes an empty result instead of an exception.
 */
class RestTariffClientTest {

    private static final String BASE = "http://tariff.test";

    private MockRestServiceServer server;
    private RestTariffClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new RestTariffClient(builder.build(), new ManifestMapper());
    }

    @Test
    void knownCodeIsMappedToTariff() {
        server.expect(requestTo(BASE + "/tariffs/TRF-1")).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"tariffCode":"TRF-1","serviceName":"Standard","baseFee":4.50,
                         "pricePerKg":1.20,"fuelSurchargeRate":0.10,"transitDays":2}
                        """, MediaType.APPLICATION_JSON));

        Optional<Tariff> tariff = client.findTariff("TRF-1");

        assertThat(tariff).isPresent();
        assertThat(tariff.get().code()).isEqualTo("TRF-1");
        assertThat(tariff.get().serviceName()).isEqualTo("Standard");
        assertThat(tariff.get().baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.get().pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.get().fuelSurchargeRate()).isEqualByComparingTo("0.10");
        server.verify();
    }

    @Test
    void unknownFieldsInTheResponseAreIgnored() {
        server.expect(requestTo(BASE + "/tariffs/TRF-1"))
                .andRespond(withSuccess("""
                        {"tariffCode":"TRF-1","serviceName":"Standard","baseFee":4.50,"pricePerKg":1.20,
                         "fuelSurchargeRate":0.10,"transitDays":2,"currency":"EUR","validUntil":"2027-01-01"}
                        """, MediaType.APPLICATION_JSON));

        assertThat(client.findTariff("TRF-1")).isPresent();
        server.verify();
    }

    @Test
    void notFoundGivesEmptyResult() {
        server.expect(requestTo(BASE + "/tariffs/TRF-350")).andRespond(withResourceNotFound());

        assertThat(client.findTariff("TRF-350")).isEmpty();
        server.verify();
    }

    @Test
    void serverErrorGivesEmptyResult() {
        server.expect(requestTo(BASE + "/tariffs/TRF-1")).andRespond(withServerError());

        assertThat(client.findTariff("TRF-1")).isEmpty();
        server.verify();
    }

    @Test
    void serviceUnavailableGivesEmptyResult() {
        server.expect(requestTo(BASE + "/tariffs/TRF-1")).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(client.findTariff("TRF-1")).isEmpty();
        server.verify();
    }

    @Test
    void unreadableJsonGivesEmptyResult() {
        server.expect(requestTo(BASE + "/tariffs/TRF-1"))
                .andRespond(withSuccess("this is not json", MediaType.APPLICATION_JSON));

        assertThat(client.findTariff("TRF-1")).isEmpty();
        server.verify();
    }

    @Test
    void refusedConnectionGivesEmptyResult() {
        // Port 1 has nothing listening on a normal machine, so the connection is refused.
        RestTariffClient unreachable = new RestTariffClient(
                RestClient.builder().baseUrl("http://localhost:1").build(), new ManifestMapper());

        assertThat(unreachable.findTariff("TRF-1")).isEmpty();
    }
}
