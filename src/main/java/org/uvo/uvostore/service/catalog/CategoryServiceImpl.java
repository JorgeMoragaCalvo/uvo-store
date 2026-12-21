package org.uvo.uvostore.service.catalog;

import org.uvo.uvostore.service.BusinessException;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.security.TenantContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

@Service
public class CategoryServiceImpl implements CategoryService{

    /** El ancho de categories.size_guide_text (V44). */
    static final int MAX_SIZE_GUIDE_TEXT = 1000;

    private final CategoryRepository categoryRepository;
    private final FileStorageService fileStorageService;

    private final org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands;

    public CategoryServiceImpl(CategoryRepository categoryRepository, FileStorageService fileStorageService,
                               org.uvo.uvostore.service.pos.PosCatalogCommandService posCatalogCommands) {
        this.posCatalogCommands = posCatalogCommands;
        this.categoryRepository = categoryRepository;
        this.fileStorageService = fileStorageService;
    }

    @Override
    @Transactional
    public Category createCategory(CategoryCommand command) {
        Category category = new Category();
        category.setStore(TenantContext.requireCurrent());
        String sizeGuideText = checkedSizeGuideText(category, command);
        applyCommonFields(category, command);
        if (command.image() != null && !command.image().isEmpty()) {
            category.setImage(fileStorageService.store(command.image(), "categories"));
        }
        applySizeGuide(category, command, sizeGuideText);
        return categoryRepository.save(category);
    }

    @Override
    @Transactional
    public Category updateCategory(Long id, CategoryCommand command) {
        Category category = categoryRepository.findById(id)
            .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (category.isDiscontinued()) {
            throw new BusinessException("Esta categoría está descontinuada: restáurala para editarla.");
        }
        String sizeGuideText = checkedSizeGuideText(category, command);
        // F4. En una categoría vinculada a UvoPOS, el nombre y la visibilidad son del POS: se piden por comando y se
        // conservan los de ahora hasta que llegue su respuesta. Lo demás (descripción, imagen, padre, orden) es local.
        var posTarget = posCatalogCommands.categoryCommandTarget(category);
        String keptName = category.getName();
        String keptSlug = category.getSlug();
        boolean keptActive = category.isActive();
        posTarget.ifPresent(mapping ->
                posCatalogCommands.requestCategoryEdit(category, mapping, command.name(), command.active()));
        applyCommonFields(category, command);
        if (posTarget.isPresent()) {
            category.setName(keptName);
            category.setSlug(keptSlug);
            category.setActive(keptActive);
        }
        if (command.image() != null && !command.image().isEmpty()) {
            if (category.getImage() != null) {
                fileStorageService.delete(category.getImage());
            }
            category.setImage(fileStorageService.store(command.image(), "categories"));
        }
        applySizeGuide(category, command, sizeGuideText);
        return categoryRepository.save(category);
    }

    /**
     * V44. El texto con que queda la guía, validado antes de tocar la categoría: un rechazo la deja como estaba. La guía es
     * la imagen y el texto la acompaña, así que un texto sin imagen (ni guardada ni en este envío) se rechaza.
     */
    private static String checkedSizeGuideText(Category category, CategoryCommand command) {
        if (command.sizeGuideText() == null) {
            return category.getSizeGuideText();
        }
        // Un multipart manda los saltos de línea como CRLF: contados así, un texto que el formulario aceptó se pasaría.
        String text = command.sizeGuideText().replace("\r\n", "\n").strip();
        if (text.isEmpty()) {
            return null;
        }
        if (category.getSizeGuideImage() == null && !hasFile(command.sizeGuideImage())) {
            throw new BusinessException("Las indicaciones de la guía de tallas acompañan a una imagen: sube la imagen o "
                    + "deja las indicaciones vacías.");
        }
        if (text.length() > MAX_SIZE_GUIDE_TEXT) {
            throw new BusinessException("Las indicaciones de la guía de tallas pueden tener hasta "
                    + MAX_SIZE_GUIDE_TEXT + " caracteres.");
        }
        return text;
    }

    private void applySizeGuide(Category category, CategoryCommand command, String text) {
        if (hasFile(command.sizeGuideImage())) {
            if (category.getSizeGuideImage() != null) {
                fileStorageService.delete(category.getSizeGuideImage());
            }
            category.setSizeGuideImage(fileStorageService.store(command.sizeGuideImage(), "size-guides"));
        }
        category.setSizeGuideText(text);
    }

    private static boolean hasFile(MultipartFile file) {
        return file != null && !file.isEmpty();
    }

    @Override
    @Transactional
    public void removeImage(Long id) {
        Category category = categoryRepository.findById(id)
            .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (category.getImage() != null) {
            fileStorageService.delete(category.getImage());
            category.setImage(null);
            categoryRepository.save(category);
        }
    }

    @Override
    @Transactional
    public void removeSizeGuide(Long id) {
        Category category = categoryRepository.findById(id)
            .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
            .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (category.getSizeGuideImage() != null) {
            fileStorageService.delete(category.getSizeGuideImage());
            category.setSizeGuideImage(null);
            category.setSizeGuideText(null);
            categoryRepository.save(category);
        }
    }

    /**
     * V40. Vacía (sin hijas ni productos, contando los descontinuados) se borra como antes, con su imagen. Si solo le
     * quedan hijas y productos descontinuados, se descontinúa: esos productos siguen apuntándole, y el reporte de
     * ventas por categoría conserva su nombre. Con algo vigente dentro, no se toca.
     */
    @Override
    @Transactional
    public DeletionOutcome deleteCategory(Long id) {
        Category category = categoryRepository.findById(id)
                        .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                        .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (category.isDiscontinued()) {
            return DeletionOutcome.DISCONTINUED;
        }

        List<Category> children = category.getChildren();
        List<Product> products = category.getProducts();
        // F4. Una categoría vinculada a UvoPOS no se borra: si se borrara, el siguiente estado del POS la volvería a crear.
        // Se descontinúa aquí y se pide su baja allí ({@code active = false}).
        var posTarget = posCatalogCommands.categoryCommandTarget(category);
        if (posTarget.isPresent() && children.stream().allMatch(Category::isDiscontinued)
                && products.stream().allMatch(Product::isDiscontinued)) {
            if (category.isActive()) {
                posCatalogCommands.requestCategoryEdit(category, posTarget.get(), null, false);
            }
            category.discontinue(Instant.now());
            categoryRepository.save(category);
            return DeletionOutcome.DISCONTINUED;
        }
        if (children.isEmpty() && products.isEmpty()) {
            if (category.getImage() != null) {
                fileStorageService.delete(category.getImage());
            }
            if (category.getSizeGuideImage() != null) {
                fileStorageService.delete(category.getSizeGuideImage());
            }
            categoryRepository.deleteById(id);
            return DeletionOutcome.DELETED;
        }

        long liveChildren = children.stream().filter(child -> !child.isDiscontinued()).count();
        long liveProducts = products.stream().filter(product -> !product.isDiscontinued()).count();
        if (liveChildren == 0 && liveProducts == 0) {
            category.discontinue(Instant.now());
            categoryRepository.save(category);
            return DeletionOutcome.DISCONTINUED;
        }

        List<String> blockers = new ArrayList<>();
        if (liveProducts > 0) {
            blockers.add(liveProducts == 1 ? "1 producto vigente" : liveProducts + " productos vigentes");
        }
        if (liveChildren > 0) {
            blockers.add(liveChildren == 1 ? "1 subcategoría vigente" : liveChildren + " subcategorías vigentes");
        }
        throw new BusinessException("La categoría tiene " + String.join(" y ", blockers)
                + ". Muévelos a otra categoría o elimínalos antes de eliminarla.");
    }

    /** V40. Vuelve a la lista del panel, inactiva. Sus productos y subcategorías siguen descontinuados. */
    @Override
    @Transactional
    public Category restoreCategory(Long id) {
        Category category = categoryRepository.findById(id)
                .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Category " + id + " not found"));
        if (!category.isDiscontinued()) {
            return category;
        }
        Category parent = category.getParent();
        if (parent != null && parent.isDiscontinued()) {
            throw new BusinessException("La categoría «" + parent.getName() + "» está descontinuada: "
                    + "restáurala antes de restaurar esta.");
        }
        category.restore();
        return categoryRepository.save(category);
    }

    private void applyCommonFields(Category category, CategoryCommand command) {
        // El padre se resuelve y valida antes de tocar los demás campos: si se rechaza, la categoría queda igual.
        Category parent = null;
        if (command.parentId() != null) {
            parent = categoryRepository.findById(command.parentId())
                .filter(c -> c.getStore().getId().equals(TenantContext.requireStoreId()))
                .orElseThrow(() -> new NoSuchElementException("Category " + command.parentId() + " not found"));
            rejectCycle(category, parent);
            if (parent.isDiscontinued()) {
                throw new BusinessException("La categoría «" + parent.getName() + "» está descontinuada: "
                        + "restáurala o elige otra categoría padre.");
            }
        }
        String slug = ProductServiceImpl.slugify(command.name());
        requireFreeSlug(category, slug);
        category.setName(command.name());
        category.setSlug(slug);
        category.setDescription(command.description());
        category.setActive(command.active());
        category.setSortOrder(command.sortOrder());
        category.setFeatured(command.isFeatured());
        category.setIcon(command.icon());
        category.setParent(parent);
    }

    /**
     * V40. Un nombre repetido como 400 en vez del 500 de {@code UNIQUE(store_id, slug)}. Pasa más ahora que una
     * categoría descontinuada conserva su slug: en ese caso se sugiere restaurarla.
     */
    private void requireFreeSlug(Category category, String slug) {
        categoryRepository.findByStoreIdAndSlug(TenantContext.requireStoreId(), slug)
                .filter(other -> !Objects.equals(other.getId(), category.getId()))
                .ifPresent(other -> {
                    throw new BusinessException(other.isDiscontinued()
                            ? "Ya existe la categoría descontinuada «" + other.getName() + "» con ese nombre. "
                                    + "Restáurala desde «Ver descontinuadas» o usa otro nombre."
                            : "Ya existe la categoría «" + other.getName() + "». Usa otro nombre.");
                });
    }

    /**
     * Una categoría no puede quedar dentro de sí misma ni de una de sus subcategorías: con un ciclo, ninguna de
     * las dos es principal y desaparecen de los menús de la tienda. Una categoría nueva (sin id) no tiene hijas.
     * `visited` corta un ciclo que ya exista en los datos entre otras categorías.
     */
    private static void rejectCycle(Category category, Category parent) {
        if (category.getId() == null) {
            return;
        }
        Set<Long> visited = new HashSet<>();
        for (Category ancestor = parent; ancestor != null && visited.add(ancestor.getId()); ancestor = ancestor.getParent()) {
            if (ancestor.getId().equals(category.getId())) {
                throw new BusinessException("Una categoría no puede quedar dentro de sí misma ni de una de sus subcategorías.");
            }
        }
    }
}
