package com.amillioncodelines.mypocket.walletcore.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.amillioncodelines.mypocket.walletcore.TestcontainersConfiguration;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/** Real servers on both ports: MockMvc does not start the management one. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
@DirtiesContext
class ManagementPortTest {

    @LocalServerPort
    int apiPort;

    @LocalManagementPort
    int managementPort;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    LoginService loginService;

    @Autowired
    Ledger ledger;

    @Autowired
    SystemWallets systemWallets;

    @Autowired
    TransactionTemplate tx;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("S12: metrics and health are served on the management port, and no other actuator endpoint is")
    void managementPort() throws Exception {
        assertThat(get(managementPort, "/actuator/prometheus", null).statusCode())
                .isEqualTo(200);
        assertThat(get(managementPort, "/actuator/health", null).body()).contains("\"status\":\"UP\"");
        assertThat(get(managementPort, "/actuator/env", null).statusCode()).isNotEqualTo(200);
    }

    @Test
    @DisplayName("S12: the API port serves only /livez and /readyz, not the actuator")
    void apiPort() throws Exception {
        assertThat(get(apiPort, "/livez", null).statusCode()).isEqualTo(200);
        assertThat(get(apiPort, "/readyz", null).statusCode()).isEqualTo(200);
        assertThat(get(apiPort, "/actuator/prometheus", null).statusCode()).isEqualTo(401);
        assertThat(get(apiPort, "/actuator/health", null).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("O1, O3, O4, O5, O6: the published metrics carry no identifier of a user, a wallet or an operation")
    void metricsCarryNoIdentifiers() throws Exception {
        var email = "metrics-" + UUID.randomUUID() + "@example.com";
        var registration = registrationService.registerCustomer(email, "secret-pass");
        var wallet = registration.wallets().getFirst();
        var reference = "PRV-" + UUID.randomUUID();
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of("10.00", wallet.currency()),
                reference,
                systemWallets.id(SystemPurpose.EXTERNAL, wallet.currency()),
                wallet.id()));
        var token = loginService.login(email, "secret-pass").value();
        assertThat(get(apiPort, "/api/v1/wallets/" + wallet.id(), token).statusCode())
                .isEqualTo(200);
        get(apiPort, "/api/v1/unknown/" + wallet.id(), token);

        var metrics = get(managementPort, "/actuator/prometheus", null).body();

        assertThat(metrics)
                .contains("mypocket_transactions_amount_sum{currency=\"" + wallet.currency() + "\",type=\"CASH_IN\"}")
                .contains("mypocket_idempotency_replayed_total{operation=\"WITHDRAWAL\"}")
                .contains("mypocket_outbox_pending ", "mypocket_outbox_pending_age_seconds ")
                .contains("mypocket_withdrawal_pending ", "mypocket_withdrawal_pending_age_seconds ")
                .contains("uri=\"/api/v1/wallets/{walletId}\"")
                .doesNotContain(
                        email,
                        reference,
                        wallet.accountNumber(),
                        wallet.id().toString(),
                        registration.user().id().toString());
    }

    private HttpResponse<String> get(int port, String path, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
