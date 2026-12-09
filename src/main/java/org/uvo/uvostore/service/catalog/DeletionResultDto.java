package org.uvo.uvostore.service.catalog;

/** V40. La respuesta de DELETE de productos y categorías, para que el panel diga qué pasó. */
public record DeletionResultDto(DeletionOutcome outcome) {
}
