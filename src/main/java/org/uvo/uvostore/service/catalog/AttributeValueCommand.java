package org.uvo.uvostore.service.catalog;

/** {@code sortOrder} nulo: al crear, el valor va al final; al editar, conserva su lugar. */
public record AttributeValueCommand(Long attributeId, String value, String slug, String colorHex, Integer sortOrder) {
}
