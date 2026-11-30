package com.amillioncodelines.mypocket.walletcore.cashout.api;

import com.amillioncodelines.mypocket.walletcore.cashout.application.WithdrawalQueries;
import com.amillioncodelines.mypocket.walletcore.cashout.application.WithdrawalView;
import com.amillioncodelines.mypocket.walletcore.cashout.application.Withdrawals;
import com.amillioncodelines.mypocket.walletcore.idempotency.api.IdempotentResponses;
import com.amillioncodelines.mypocket.walletcore.idempotency.application.Idempotency;
import com.amillioncodelines.mypocket.walletcore.shared.api.CurrentUser;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class WithdrawalController {

    private final Withdrawals withdrawals;
    private final WithdrawalQueries withdrawalQueries;

    WithdrawalController(Withdrawals withdrawals, WithdrawalQueries withdrawalQueries) {
        this.withdrawals = withdrawals;
        this.withdrawalQueries = withdrawalQueries;
    }

    @PostMapping("/wallets/{walletId}/withdrawals")
    ResponseEntity<String> request(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = IdempotentResponses.KEY_HEADER, required = false)
                    @NotNull
                    @Pattern(regexp = Idempotency.KEY_PATTERN, message = IdempotentResponses.KEY_MESSAGE)
                    String idempotencyKey,
            @PathVariable UUID walletId,
            @Valid @RequestBody WithdrawalRequest request) {
        var command = new Withdrawals.Command(
                walletId, new BigDecimal(request.amount()).setScale(Money.SCALE), request.destination());
        return IdempotentResponses.of(withdrawals.request(CurrentUser.id(jwt), idempotencyKey, command));
    }

    @GetMapping("/withdrawals/{withdrawalId}")
    WithdrawalView withdrawal(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID withdrawalId) {
        return withdrawalQueries.withdrawalOf(CurrentUser.id(jwt), withdrawalId);
    }
}
