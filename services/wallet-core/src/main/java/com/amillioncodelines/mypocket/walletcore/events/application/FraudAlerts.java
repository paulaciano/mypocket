package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.events.infrastructure.ProcessedEventRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import java.time.Clock;
import java.util.Set;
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
    // Only the canonical form: UUID.fromString also accepts shortened ones like "1-1-1-1-1".
    private static final Pattern UUID_TEXT = Pattern.compile("\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}");
    private static final Set<String> REQUESTABLE =
            Set.of(WalletStatus.DEBIT_BLOCKED.name(), WalletStatus.FROZEN.name());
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
            discard(eventId, problem);
            return;
        }
        var payload = envelope.get("payload");
        var walletId = uuid(payload.get("walletId"));
        if (walletId == null) {
            discard(eventId, "no valid walletId");
            return;
        }
        var requested = text(payload.get("requestedStatus"));
        // Set.of(...).contains(null) throws.
        if (requested == null || !REQUESTABLE.contains(requested)) {
            discard(eventId, "no valid requestedStatus");
            return;
        }
        var rule = rule(payload.get("rule"));
        apply(new Alert(eventId, walletId, WalletStatus.valueOf(requested), rule, reason(rule, payload.get("detail"))));
    }

    private static void discard(UUID eventId, String problem) {
        log.warn("Fraud alert {} discarded: {}", eventId, problem);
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

    /** E6: what makes the envelope impossible to apply, or {@code null}. */
    private static String problem(JsonNode envelope) {
        if (!TYPE.equals(text(envelope.get("type")))) {
            return "not a " + TYPE;
        }
        var version = envelope.get("version");
        if (version == null || !version.isInt() || version.intValue() != VERSION) {
            return "unknown version";
        }
        var payload = envelope.get("payload");
        return payload == null || !payload.isObject() ? "no payload" : null;
    }

    private static String rule(JsonNode node) {
        var rule = text(node);
        return rule != null && RULE.matcher(rule).matches() ? rule : UNKNOWN_RULE;
    }

    /** W13: "rule: detail", or only the rule if the detail does not follow the contract. */
    private static String reason(String rule, JsonNode detail) {
        var text = text(detail);
        return text != null
                        && text.codePointCount(0, text.length()) <= DETAIL_MAX_LENGTH
                        && DETAIL.matcher(text).matches()
                ? rule + ": " + text
                : rule;
    }

    private static UUID uuid(JsonNode node) {
        var text = text(node);
        return text != null && UUID_TEXT.matcher(text).matches() ? UUID.fromString(text) : null;
    }

    /**
     * The node's text if it is a JSON string, otherwise {@code null}: {@code asString()} would turn numbers into
     * text and throw on objects and arrays, and an exception here would retry the alert forever.
     */
    private static String text(JsonNode node) {
        return node == null ? null : node.stringValue(null);
    }
}
