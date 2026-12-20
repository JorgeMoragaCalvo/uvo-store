package org.uvo.uvostore.controller.admin.catalog;

/** {@code sortOrder} nulo: al crear, el valor va al final; al editar, conserva su lugar. */
public record AttributeValueRequest(String value, String slug, String colorHex, Integer sortOrder) {
}
