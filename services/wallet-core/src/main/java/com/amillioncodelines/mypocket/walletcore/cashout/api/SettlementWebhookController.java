package com.amillioncodelines.mypocket.walletcore.cashout.api;

import com.amillioncodelines.mypocket.walletcore.cashout.application.Settlements;
import com.amillioncodelines.mypocket.walletcore.shared.webhook.VerifiedWebhook;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated by the provider signature, verified before this controller runs (S5). */
@RestController
@SecurityRequirements
@RequestMapping("/api/v1/webhooks")
class SettlementWebhookController {

    private final Settlements settlements;

    SettlementWebhookController(Settlements settlements) {
        this.settlements = settlements;
    }

    /** CO8: {@code 200} for the first settlement and for an identical repetition. */
    @PostMapping("/withdrawals/{withdrawalId}/settlement")
    @Parameter(name = "X-Provider-Timestamp", in = ParameterIn.HEADER, required = true, description = "Unix seconds")
    @Parameter(
            name = "X-Provider-Signature",
            in = ParameterIn.HEADER,
            required = true,
            description = "sha256= + hex HMAC-SHA256 of timestamp + \".\" + raw body")
    Settlements.Result settle(
            @PathVariable UUID withdrawalId, @Valid @RequestBody SettlementRequest request, HttpServletRequest http) {
        VerifiedWebhook.require(http);
        // S6: a settlement signed for one withdrawal cannot be replayed on another withdrawal's path.
        if (!withdrawalId.equals(request.withdrawalId())) {
            throw new WithdrawalIdMismatchException();
        }
        return settlements.settle(withdrawalId, request.outcome(), request.reference());
    }
}
