package com.ghostprotocol.backend.guardian;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the repository against a real database technology boundary (H2
 * in Postgres-compatible mode), per the same precedent as
 * BungieOAuthTokenRepositoryTest (M3 step 1, ticket 02).
 */
@DataJpaTest
class LinkedDestinyAccountRepositoryTest {

    @Autowired
    private LinkedDestinyAccountRepository accountRepository;

    @Test
    void savesAndFindsByDestinyMembershipIdAndMembershipType() {
        LinkedDestinyAccount account = newAccount(1L, "222222", 3);
        accountRepository.save(account);

        Optional<LinkedDestinyAccount> found =
                accountRepository.findByDestinyMembershipIdAndMembershipType("222222", 3);

        assertThat(found).isPresent();
        assertThat(found.get().getUserId()).isEqualTo(1L);
        assertThat(found.get().isCrossSavePrimary()).isTrue();
        assertThat(found.get().getApplicableMembershipTypes()).containsExactly(3, 2);
    }

    @Test
    void findsByUserId() {
        accountRepository.save(newAccount(5L, "222222", 3));
        accountRepository.save(newAccount(5L, "333333", 2));
        accountRepository.save(newAccount(6L, "444444", 1));

        assertThat(accountRepository.findByUserId(5L)).hasSize(2);
    }

    @Test
    void enforcesUniqueDestinyMembershipIdAndMembershipType() {
        accountRepository.save(newAccount(1L, "222222", 3));
        accountRepository.flush();

        assertThatThrownBy(() -> {
            accountRepository.save(newAccount(2L, "222222", 3));
            accountRepository.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static LinkedDestinyAccount newAccount(Long userId, String destinyMembershipId, int membershipType) {
        LinkedDestinyAccount account = new LinkedDestinyAccount();
        account.setUserId(userId);
        account.setDestinyMembershipId(destinyMembershipId);
        account.setMembershipType(membershipType);
        account.setCrossSavePrimary(true);
        account.setOverridden(false);
        account.setCrossSaveOverrideType(membershipType);
        account.setApplicableMembershipTypes(new Integer[] {3, 2});
        return account;
    }
}
