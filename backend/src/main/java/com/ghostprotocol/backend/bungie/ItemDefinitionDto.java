package com.ghostprotocol.backend.bungie;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One DestinyInventoryItemDefinition entry, reduced to what is read. Package-private by design. */
@JsonIgnoreProperties(ignoreUnknown = true)
record ItemDefinitionDto(
        Long hash,
        Integer itemType,
        String itemTypeDisplayName,
        Integer defaultDamageType,
        DisplayPropertiesDto displayProperties,
        InventoryDto inventory) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DisplayPropertiesDto(String name, String icon) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record InventoryDto(Integer tierType) {
    }
}
