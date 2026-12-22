package com.ghostprotocol.backend.weapon;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Set;

public interface WeaponDefinitionRepository extends JpaRepository<WeaponDefinition, Long> {

    @Query("select w.itemHash from WeaponDefinition w")
    Set<Long> findAllItemHashes();
}
