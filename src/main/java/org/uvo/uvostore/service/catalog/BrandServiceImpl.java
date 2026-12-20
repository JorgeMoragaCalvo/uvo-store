package org.uvo.uvostore.service.catalog;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.repository.BrandRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.security.TenantContext;
import org.uvo.uvostore.service.BusinessException;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Etapa 2 por rubro. Las marcas de la tienda. El slug sale del nombre, sin tildes, y cambia con él: es el valor del filtro
 * {@code /shop?brand=...}. Es también lo que impide repetir una marca («Nike» y «NIKE» dan el mismo).
 */
@Service
public class BrandServiceImpl implements BrandService {

    private static final int MAX_NAME = 80;

    private final BrandRepository brandRepository;
    private final ProductRepository productRepository;

    public BrandServiceImpl(BrandRepository brandRepository, ProductRepository productRepository) {
        this.brandRepository = brandRepository;
        this.productRepository = productRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BrandDto> listAll() {
        Long storeId = TenantContext.requireStoreId();
        Map<Long, Long> counts = productRepository.countByBrand(storeId).stream()
                .collect(Collectors.toMap(ProductRepository.BrandProductCount::getBrandId,
                        ProductRepository.BrandProductCount::getTotal));
        return brandRepository.findByStoreIdOrderByNameAsc(storeId).stream()
                .map(brand -> toDto(brand, counts.getOrDefault(brand.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional
    public BrandDto createBrand(String name) {
        Brand brand = new Brand();
        brand.setStore(TenantContext.requireCurrent());
        applyName(brand, name);
        return toDto(brandRepository.save(brand), 0);
    }

    @Override
    @Transactional
    public BrandDto renameBrand(Long id, String name) {
        Brand brand = findOrThrow(id);
        applyName(brand, name);
        return toDto(brandRepository.save(brand), productRepository.countByBrandId(id));
    }

    /** Una marca en uso no se elimina, ni siquiera si solo la usan productos descontinuados: se pueden restaurar. */
    @Override
    @Transactional
    public void deleteBrand(Long id) {
        Brand brand = findOrThrow(id);
        long uses = productRepository.countByBrandId(id);
        if (uses > 0) {
            long discontinued = productRepository.countByBrandIdAndDiscontinuedAtIsNotNull(id);
            String detail = discontinued == 0 ? ""
                    : discontinued == 1 ? " (1 descontinuado)" : " (" + discontinued + " descontinuados)";
            throw new BusinessException("La marca «" + brand.getName() + "» la "
                    + (uses == 1 ? "usa 1 producto" : "usan " + uses + " productos") + detail
                    + ": no se puede eliminar. Quítala antes de "
                    + (uses == 1 ? "ese producto." : "esos productos."));
        }
        brandRepository.delete(brand);
    }

    // Todo se valida antes de tocar la marca: si se rechaza, queda igual.
    private void applyName(Brand brand, String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            throw new BusinessException("Indica el nombre de la marca.");
        }
        if (name.length() > MAX_NAME) {
            throw new BusinessException("El nombre de la marca puede tener hasta " + MAX_NAME + " caracteres.");
        }
        String slug = AttributeServiceImpl.slugOf(name);
        if (slug.isEmpty()) {
            throw new BusinessException("El nombre de la marca debe tener letras o números.");
        }
        brandRepository.findByStoreIdAndSlug(TenantContext.requireStoreId(), slug)
                .filter(other -> !other.getId().equals(brand.getId()))
                .ifPresent(other -> {
                    throw new BusinessException("Ya existe la marca «" + other.getName() + "».");
                });
        brand.setName(name);
        brand.setSlug(slug);
    }

    private Brand findOrThrow(Long id) {
        return brandRepository.findById(id)
                .filter(brand -> brand.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Brand " + id + " not found"));
    }

    private static BrandDto toDto(Brand brand, long productsCount) {
        return new BrandDto(brand.getId(), brand.getName(), brand.getSlug(), productsCount);
    }
}
