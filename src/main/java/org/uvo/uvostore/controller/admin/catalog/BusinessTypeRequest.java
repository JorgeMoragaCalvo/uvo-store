package org.uvo.uvostore.controller.admin.catalog;

import jakarta.validation.constraints.NotNull;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;

public record BusinessTypeRequest(@NotNull(message = "Elige el rubro de la tienda") BusinessType businessType) {
}
