package com.amillioncodelines.mypocket.walletcore.wallet.api;

import com.amillioncodelines.mypocket.walletcore.shared.api.CurrentUser;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/wallets")
class AdminWalletController {

    private final WalletStatusChanges statusChanges;

    AdminWalletController(WalletStatusChanges statusChanges) {
        this.statusChanges = statusChanges;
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
}
