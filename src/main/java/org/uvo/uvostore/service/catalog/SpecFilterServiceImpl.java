package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.SpecFilter;
import org.uvo.uvostore.entity.catalog.SpecKeys;
import org.uvo.uvostore.repository.ProductSpecRepository;
import org.uvo.uvostore.repository.ProductSpecRepository.SpecUsage;
import org.uvo.uvostore.repository.SpecFilterRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Etapa 3 por rubro. Qué características sirven de filtro en la tienda. Las elige el comerciante: «Material» sirve; «Modo
 * de uso», distinto en cada producto, no.
 */
@Service
public class SpecFilterServiceImpl implements SpecFilterService {

    static final int MAX_FILTERS = 10;

    private final SpecFilterRepository specFilterRepository;
    private final ProductSpecRepository productSpecRepository;

    public SpecFilterServiceImpl(SpecFilterRepository specFilterRepository, ProductSpecRepository productSpecRepository) {
        this.specFilterRepository = specFilterRepository;
        this.productSpecRepository = productSpecRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<SpecFilterDto> list() {
        Long storeId = TenantContext.requireStoreId();
        return toDtos(specFilterRepository.findByStoreIdOrderBySortOrderAsc(storeId), usage(storeId));
    }

    @Override
    @Transactional
    public List<SpecFilterDto> replace(List<String> keys) {
        if (keys == null) {
            throw new BusinessException("Indica qué características sirven de filtro.");
        }
        if (keys.size() > MAX_FILTERS) {
            throw new BusinessException("La tienda puede mostrar hasta " + MAX_FILTERS + " características como filtro.");
        }
        Long storeId = TenantContext.requireStoreId();
        Map<String, SpecUsage> usage = usage(storeId);
        Map<String, SpecFilter> current = specFilterRepository.findByStoreIdOrderBySortOrderAsc(storeId).stream()
                .collect(Collectors.toMap(SpecFilter::getNameKey, Function.identity()));

        // Todo se valida antes de tocar la lista: si se rechaza, queda igual.
        Set<String> seen = new HashSet<>();
        for (String key : keys) {
            if (key == null || !seen.add(key)) {
                throw new BusinessException("Hay una característica repetida o vacía en la lista de filtros.");
            }
            // Una que ya filtraba se conserva, aunque hoy ningún producto la use.
            if (!current.containsKey(key)) {
                requireFilterable(key, usage.get(key));
            }
        }

        List<SpecFilter> saved = new ArrayList<>();
        for (String key : keys) {
            // Se reutiliza la fila: borrar todas e insertar de nuevo choca con UNIQUE (store_id, name_key).
            SpecFilter filter = current.remove(key);
            if (filter == null) {
                filter = SpecFilter.builder().store(TenantContext.requireCurrent()).nameKey(key).build();
            }
            if (usage.containsKey(key)) {
                filter.setName(usage.get(key).getName());
            }
            filter.setSortOrder(saved.size() + 1);
            saved.add(specFilterRepository.save(filter));
        }
        specFilterRepository.deleteAll(current.values());
        return toDtos(saved, usage);
    }

    private static void requireFilterable(String key, SpecUsage usage) {
        if (usage == null) {
            throw new BusinessException("Ningún producto tiene la característica «" + key + "». Recarga la página.");
        }
        if (usage.getFilterableValues() == 0) {
            throw new BusinessException("«" + usage.getName() + "» no sirve como filtro: todos sus valores pasan de "
                    + SpecKeys.MAX_VALUE_KEY + " caracteres.");
        }
    }

    private Map<String, SpecUsage> usage(Long storeId) {
        return productSpecRepository.findUsageByStoreId(storeId).stream()
                .collect(Collectors.toMap(SpecUsage::getNameKey, Function.identity()));
    }

    private static List<SpecFilterDto> toDtos(List<SpecFilter> filters, Map<String, SpecUsage> usage) {
        List<SpecFilterDto> rows = new ArrayList<>();
        Set<String> enabled = new LinkedHashSet<>();
        for (SpecFilter filter : filters) {
            SpecUsage used = usage.get(filter.getNameKey());
            enabled.add(filter.getNameKey());
            rows.add(new SpecFilterDto(filter.getNameKey(), filter.getName(),
                    used == null ? 0 : used.getProducts(), used == null ? 0 : used.getFilterableValues(), true));
        }
        usage.values().stream()
                .filter(used -> !enabled.contains(used.getNameKey()))
                .sorted(Comparator.comparing(SpecUsage::getProducts, Comparator.reverseOrder())
                        .thenComparing(SpecUsage::getName, new NaturalOrder()))
                .forEach(used -> rows.add(new SpecFilterDto(used.getNameKey(), used.getName(), used.getProducts(),
                        used.getFilterableValues(), false)));
        return rows;
    }
}
