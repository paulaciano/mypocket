package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.events.infrastructure.ProcessedEventRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import java.time.Clock;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Applies the fraud alerts of the {@code fraud.alerts} topic (E2, E4, E6, W6, W13). */
@Service
public class FraudAlerts {

    private static final Logger log = LoggerFactory.getLogger(FraudAlerts.class);

    private static final String TYPE = "FraudAlertTriggered";
    private static final int VERSION = 1;
    private static final Pattern RULE = Pattern.compile("[A-Z0-9_]{1,50}");
    private static final Pattern DETAIL = Pattern.compile("[^\\p{Cc}\\p{Cf}\\p{Cs}\\p{Zl}\\p{Zp}]+");
    private static final int DETAIL_MAX_LENGTH = 120;
    static final String UNKNOWN_RULE = "UNKNOWN_RULE";

    private record Alert(UUID eventId, UUID walletId, WalletStatus requestedStatus, String rule, String reason) {}

    private final ProcessedEventRepository processed;
    private final WalletStatusChanges statusChanges;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final Clock clock;

    FraudAlerts(
            ProcessedEventRepository processed,
            WalletStatusChanges statusChanges,
            PlatformTransactionManager transactionManager,
            JsonMapper json,
            Clock clock) {
        this.processed = processed;
        this.statusChanges = statusChanges;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
    }

    /** Throws only if the alert could not be processed now (e.g. the database is down), so it is retried. */
    public void received(String message) {
        JsonNode envelope;
        try {
            envelope = message == null ? null : json.readTree(message);
        } catch (JacksonException ex) {
            envelope = null;
        }
        if (envelope == null || !envelope.isObject()) {
            log.warn("Fraud alert discarded: not a JSON object");
            return;
        }
        var eventId = uuid(envelope.get("eventId"));
        if (eventId == null) {
            log.warn("Fraud alert discarded: no valid eventId");
            return;
        }
        var problem = problem(envelope);
        if (problem != null) {
            log.warn("Fraud alert {} discarded: {}", eventId, problem);
            return;
        }
        var payload = envelope.get("payload");
        apply(new Alert(
                eventId,
                uuid(payload.get("walletId")),
                WalletStatus.valueOf(payload.get("requestedStatus").asString()),
                rule(payload.get("rule")),
                reason(payload.get("rule"), payload.get("detail"))));
    }

    private void apply(Alert alert) {
        transactions.executeWithoutResult(status -> {
            if (processed.markProcessed(alert.eventId(), clock.instant()) == 0) {
                log.info("Fraud alert {} already processed", alert.eventId());
                return;
            }
            var result = statusChanges.restrictByFraudAlert(alert.walletId(), alert.requestedStatus(), alert.reason());
            if (result.isEmpty()) {
                status.setRollbackOnly();
                log.warn(
                        "Fraud alert {} discarded: wallet {} is not a customer wallet",
                        alert.eventId(),
                        alert.walletId());
                return;
            }
            log.info(
                    "Fraud alert {} ({}) for wallet {} asked for {}; the wallet is {}",
                    alert.eventId(),
                    alert.rule(),
                    alert.walletId(),
                    alert.requestedStatus(),
                    result.get());
        });
    }

    /** E6: what makes the alert impossible to apply, or {@code null}. */
    private static String problem(JsonNode envelope) {
        var type = envelope.get("type");
        if (type == null || !type.isString() || !TYPE.equals(type.asString())) {
            return "not a " + TYPE;
        }
        var version = envelope.get("version");
        if (version == null || !version.isInt() || version.intValue() != VERSION) {
            return "unknown version";
        }
        var payload = envelope.get("payload");
        if (payload == null || !payload.isObject()) {
            return "no payload";
        }
        if (uuid(payload.get("walletId")) == null) {
            return "no valid walletId";
        }
        var requested = payload.get("requestedStatus");
        if (requested == null
                || !requested.isString()
                || !(requested.asString().equals(WalletStatus.DEBIT_BLOCKED.name())
                        || requested.asString().equals(WalletStatus.FROZEN.name()))) {
            return "no valid requestedStatus";
        }
        return null;
    }

    private static String rule(JsonNode rule) {
        return rule != null && rule.isString() && RULE.matcher(rule.asString()).matches()
                ? rule.asString()
                : UNKNOWN_RULE;
    }

    /** W13: "rule: detail", or only the rule if the detail does not follow the contract. */
    private static String reason(JsonNode rule, JsonNode detail) {
        var reason = rule(rule);
        if (detail != null && detail.isString()) {
            var text = detail.asString();
            if (text.codePointCount(0, text.length()) <= DETAIL_MAX_LENGTH
                    && DETAIL.matcher(text).matches()) {
                return reason + ": " + text;
            }
        }
        return reason;
    }

    /** Only the canonical form: {@link UUID#fromString} also accepts shortened ones like "1-1-1-1-1". */
    private static UUID uuid(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        try {
            var uuid = UUID.fromString(node.asString());
            return uuid.toString().equalsIgnoreCase(node.asString()) ? uuid : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
