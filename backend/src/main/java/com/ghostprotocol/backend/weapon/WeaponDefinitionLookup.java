package com.ghostprotocol.backend.weapon;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Finds weapon_definition rows for other modules, which never write that table themselves. */
@Component
public class WeaponDefinitionLookup {

    private final WeaponDefinitionRepository repository;

    WeaponDefinitionLookup(WeaponDefinitionRepository repository) {
        this.repository = repository;
    }

    /**
     * The row ID for each item hash. A hash the manifest hasn't given us yet
     * gets a placeholder, which the next refresh that lists it fills in.
     */
    @Transactional
    public Map<Long, Long> idsByItemHash(Collection<Long> itemHashes) {
        Set<Long> missing = new HashSet<>(itemHashes);
        repository.findByItemHashIn(itemHashes).forEach(weapon -> missing.remove(weapon.getItemHash()));
        // In hash order, so two saves adding the same weapons can't deadlock.
        new TreeSet<>(missing).forEach(repository::insertPlaceholderIfMissing);
        return repository.findByItemHashIn(itemHashes).stream()
                .collect(Collectors.toMap(WeaponDefinition::getItemHash, WeaponDefinition::getId));
    }
}
