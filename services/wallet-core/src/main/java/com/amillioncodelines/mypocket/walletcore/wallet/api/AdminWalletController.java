package com.amillioncodelines.mypocket.walletcore.wallet.api;

import com.amillioncodelines.mypocket.walletcore.shared.api.CurrentUser;
import com.amillioncodelines.mypocket.walletcore.shared.api.InvalidParametersException;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletQueries;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletReplacement;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/wallets")
class AdminWalletController {

    private final WalletStatusChanges statusChanges;
    private final WalletReplacement replacement;
    private final WalletQueries queries;

    AdminWalletController(WalletStatusChanges statusChanges, WalletReplacement replacement, WalletQueries queries) {
        this.statusChanges = statusChanges;
        this.replacement = replacement;
        this.queries = queries;
    }

    /** W11: exactly one of the two parameters. */
    @GetMapping
    List<AdminWalletResponse> find(
            @RequestParam(required = false) UUID ownerId,
            @RequestParam(required = false) @Pattern(regexp = "\\d{10}") String accountNumber) {
        if ((ownerId == null) == (accountNumber == null)) {
            throw new InvalidParametersException(
                    List.of("accountNumber", "ownerId"), "give exactly one of ownerId and accountNumber");
        }
        var found = ownerId != null
                ? queries.customerWalletsOf(ownerId)
                : queries.customerWalletsByAccountNumber(accountNumber);
        return found.stream().map(AdminWalletResponse::from).toList();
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
