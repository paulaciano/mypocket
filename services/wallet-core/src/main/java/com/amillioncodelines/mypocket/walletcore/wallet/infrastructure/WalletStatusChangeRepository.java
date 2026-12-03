package com.amillioncodelines.mypocket.walletcore.wallet.infrastructure;

import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatusChange;
import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Append-only: no update or delete methods (W13). */
public interface WalletStatusChangeRepository extends Repository<WalletStatusChange, UUID> {

    WalletStatusChange save(WalletStatusChange change);

    List<WalletStatusChange> findByWalletIdOrderByCreatedAtAscIdAsc(UUID walletId);
}
