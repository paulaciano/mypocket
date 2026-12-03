package com.amillioncodelines.mypocket.walletcore.wallet.api;

import com.amillioncodelines.mypocket.walletcore.shared.api.CurrentUser;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletReplacement;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/wallets")
class AdminWalletController {

    private final WalletStatusChanges statusChanges;
    private final WalletReplacement replacement;

    AdminWalletController(WalletStatusChanges statusChanges, WalletReplacement replacement) {
        this.statusChanges = statusChanges;
        this.replacement = replacement;
    }

    @PutMapping("/{walletId}/status")
    AdminWalletResponse setStatus(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID walletId,
            @Valid @RequestBody StatusChangeRequest request) {
        var wallet = statusChanges.setByAdmin(
                CurrentUser.id(jwt), walletId, WalletStatus.valueOf(request.status()), request.reason());
        return AdminWalletResponse.from(wallet);
    }

    @PostMapping("/{walletId}/replacement")
    @ResponseStatus(HttpStatus.CREATED)
    AdminWalletResponse replace(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID walletId,
            @Valid @RequestBody ReplacementRequest request) {
        return AdminWalletResponse.from(replacement.replace(CurrentUser.id(jwt), walletId, request.reason()));
    }
}
