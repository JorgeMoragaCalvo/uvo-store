package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.BusinessType;

import java.util.List;

public interface BusinessTemplateService {

    /** El rubro de la tienda actual y lo que le falta de su plantilla. */
    BusinessTypeDto current();

    /** Cambia el rubro de la tienda actual. No toca su catálogo. */
    BusinessTypeDto changeType(BusinessType type);

    /** Agrega a la tienda actual lo que le falta de su plantilla. Repetirlo no hace nada. */
    BusinessTypeDto addSuggestions();

    /** Los nombres de características de la plantilla de la tienda actual. */
    List<String> suggestedSpecs();

    /** Para el alta: la plantilla en una tienda recién creada, sin pasar por {@code TenantContext}. */
    void applyTo(Store store);
}
