package com.amillioncodelines.mypocket.walletcore.wallet.infrastructure;

import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatusChange;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WalletStatusChangeRepository extends JpaRepository<WalletStatusChange, UUID> {

    List<WalletStatusChange> findByWalletIdOrderByCreatedAtAscIdAsc(UUID walletId);
}
