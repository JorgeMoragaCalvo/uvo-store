package org.uvo.uvostore.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.AttributeValue;
import org.uvo.uvostore.entity.catalog.Brand;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductSpec;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.ProductVariationAttribute;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.catalog.enums.ProductType;
import org.uvo.uvostore.entity.customer.Customer;
import org.uvo.uvostore.entity.customer.enums.AccountStatus;
import org.uvo.uvostore.entity.security.Permission;
import org.uvo.uvostore.entity.security.Role;
import org.uvo.uvostore.entity.security.User;
import org.uvo.uvostore.entity.settings.Setting;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.entity.tenant.enums.StoreStatus;
import org.uvo.uvostore.repository.AttributeRepository;
import org.uvo.uvostore.repository.BrandRepository;
import org.uvo.uvostore.repository.CategoryRepository;
import org.uvo.uvostore.repository.CustomerRepository;
import org.uvo.uvostore.repository.PermissionRepository;
import org.uvo.uvostore.repository.RoleRepository;
import org.uvo.uvostore.repository.ProductRepository;
import org.uvo.uvostore.repository.ProductVariationRepository;
import org.uvo.uvostore.repository.SettingRepository;
import org.uvo.uvostore.repository.StoreRepository;
import org.uvo.uvostore.repository.UserRepository;
import org.uvo.uvostore.security.JwtService;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Every test method runs inside one Spring-managed transaction, auto-rolled-back at the end —
// fixtures created via the repositories below are visible to MockMvc-dispatched controller calls
// within the SAME test method (they share the same persistence context via propagation=REQUIRED),
// and nothing needs manual SQL cleanup afterward. AFTER_COMMIT listeners (POS notification, stock
// decrement) never fire under this setup since no real commit happens — that's desired here.
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
public abstract class IntegrationTestSupport {

    // Unique-per-JVM-run counter so parallel/repeated test methods never collide on slug/email/sku
    // uniqueness constraints, without needing @DirtiesContext or manual per-test prefixes.
    private static final AtomicLong SEQ = new AtomicLong(System.currentTimeMillis() % 1_000_000);

    @Autowired
    protected MockMvc mockMvc;
    protected final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired
    protected StoreRepository storeRepository;
    @Autowired
    protected UserRepository userRepository;
    @Autowired
    protected CustomerRepository customerRepository;
    @Autowired
    protected CategoryRepository categoryRepository;
    @Autowired
    protected ProductRepository productRepository;
    @Autowired
    protected PasswordEncoder passwordEncoder;
    @Autowired
    protected SettingRepository settingRepository;
    @Autowired
    protected RoleRepository roleRepository;
    @Autowired
    protected PermissionRepository permissionRepository;
    @Autowired
    protected JwtService jwtService;
    @Autowired
    protected JdbcTemplate jdbcTemplate;
    @Autowired
    protected AttributeRepository attributeRepository;
    @Autowired
    protected BrandRepository brandRepository;
    @Autowired
    protected ProductVariationRepository variationRepository;

    protected static final String TEST_PASSWORD = "password123";

    protected static long nextSeq() {
        return SEQ.incrementAndGet();
    }

    /**
     * Bytes of a real 1x1 PNG. Uploads are validated by magic bytes since A8, so a fixture can no
     * longer be an arbitrary string with a .png name — that's exactly what the validator rejects.
     */
    protected static byte[] pngBytes() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo generar el PNG de prueba", e);
        }
    }

    protected String hostHeader(Store store) {
        return store.getSlug() + ".localhost";
    }

    protected Store createStore(String slugPrefix) {
        return createStore(slugPrefix, StoreStatus.ACTIVE);
    }

    /**
     * G5: una tienda suspendida no vende — TenantResolutionFilter responde 403 a todo lo que no sea
     * /api/platform/** (ni, desde PROD-23, los retornos de pago). Se crea directamente en ese estado para los
     * tests que no son de la suspensión; la suspensión en sí (POST /api/platform/stores/{id}/suspend) la
     * prueban StoreLifecycleTest y StoreClosureTest.
     */
    protected Store createStore(String slugPrefix, StoreStatus status) {
        Store store = Store.builder()
                .name(slugPrefix + " Test Store")
                .slug(slugPrefix + "-" + nextSeq())
                .status(status)
                .build();
        Store saved = storeRepository.save(store);
        enableBankTransfer(saved);
        return saved;
    }

    /**
     * IMP-07. El pago manual es una transferencia que la tienda tiene que configurar; las tiendas de prueba la traen
     * activada para que las pruebas que no son de pagos sigan comprando con {@code paymentMethod=manual}. Las que
     * prueban la transferencia apagada usan {@link #disableBankTransfer}.
     */
    protected void enableBankTransfer(Store store) {
        jdbcTemplate.update("""
                INSERT INTO bank_transfer_settings (store_id, enabled, holder_name, holder_rut, bank_name,
                    account_type, account_number, notice_email, payment_window_hours, created_at, updated_at)
                VALUES (?, true, 'Tienda de Prueba SpA', '76123456-0', 'Banco de Prueba', 'CORRIENTE', '000123456',
                    'pagos@test.local', 48, now(), now())
                ON CONFLICT (store_id) DO UPDATE SET enabled = true
                """, store.getId());
    }

    protected void disableBankTransfer(Store store) {
        jdbcTemplate.update("UPDATE bank_transfer_settings SET enabled = false WHERE store_id = ?", store.getId());
    }

    /**
     * A full-access admin. Since A1 every /api/admin endpoint carries a @PreAuthorize and no role
     * means no permissions, so a roleless user would get 403 everywhere — this assigns a role
     * holding the whole catalogue, keeping every test that isn't about permissions saying what it
     * meant to say. Same idea as disableShipping() for A7.
     */
    protected User createAdmin(Store store, String emailPrefix) {
        return createAdmin(store, emailPrefix, permissionRepository.findAll());
    }

    /**
     * An admin restricted to the named permissions for testing the checks themselves.
     * e.g., createAdmin(store, "readonly", "products.view")
     */
    protected User createAdminWithPermissions(Store store, String emailPrefix, String... permissionNames) {
        Set<String> wanted = Set.of(permissionNames);
        return createAdmin(store, emailPrefix,
                permissionRepository.findAll().stream().filter(p -> wanted.contains(p.getName())).toList());
    }

    private User createAdmin(Store store, String emailPrefix, List<Permission> permissions) {
        Role role = new Role();
        role.setStore(store);
        // Unique per store AND per test: roles are UNIQUE(store_id, name, guard_name), and a store
        // may end up with several roles across a test method.
        role.setName("Rol " + emailPrefix + "-" + nextSeq());
        role.setPermissions(new HashSet<>(permissions));
        Role savedRole = roleRepository.save(role);

        User user = User.builder()
                .store(store)
                .name("Admin " + emailPrefix)
                .email(emailPrefix + "-" + nextSeq() + "@test.local")
                .password(passwordEncoder.encode(TEST_PASSWORD))
                .isActive(true)
                .isAdmin(true)
                .roles(new HashSet<>(Set.of(savedRole)))
                .build();
        return userRepository.save(user);
    }

    protected Customer createCustomer(Store store, String emailPrefix) {
        Customer customer = new Customer();
        customer.setStore(store);
        customer.setEmail(emailPrefix + "-" + nextSeq() + "@test.local");
        customer.setPassword(passwordEncoder.encode(TEST_PASSWORD));
        customer.setFirstName("Test");
        customer.setLastName("Customer");
        customer.setAccountStatus(AccountStatus.ACTIVE);
        return customerRepository.save(customer);
    }

    protected Category createCategory(Store store, String namePrefix) {
        long seq = nextSeq();
        Category category = Category.builder()
                .store(store)
                .name(namePrefix + " " + seq)
                .slug("cat-" + seq)
                .active(true)
                .build();
        return categoryRepository.save(category);
    }

    protected Product createProduct(Store store, Category category, String namePrefix, BigDecimal price) {
        long seq = nextSeq();
        Product product = Product.builder()
                .store(store)
                .category(category)
                .name(namePrefix + " " + seq)
                .slug("prod-" + seq)
                .sku("SKU-" + seq)
                .productType(ProductType.SIMPLE)
                .price(price)
                .stock(10)
                .manageStock(true)
                .active(true)
                .isFeatured(true)
                .build();
        return productRepository.save(product);
    }

    /**
     * Etapa 1 por rubro. Un producto con variantes como lo deja {@code createVariableProduct}: SKU sintético, precio y
     * stock en 0 (los resume de sus variantes) y sin «Gestionar stock».
     */
    protected Product createVariableProduct(Store store, Category category, String namePrefix) {
        long seq = nextSeq();
        Product product = Product.builder()
                .store(store)
                .category(category)
                .name(namePrefix + " " + seq)
                .slug("prod-" + seq)
                .sku("VAR-" + seq)
                .productType(ProductType.VARIABLE)
                .price(BigDecimal.ZERO)
                .stock(0)
                .manageStock(false)
                .active(true)
                .build();
        return productRepository.save(product);
    }

    /**
     * Etapa 1 por rubro. Un atributo con sus valores, en ese orden ({@code sortOrder} 1, 2…). Un valor puede traer su
     * color: {@code "Rojo=#d32f2f"}.
     */
    protected Attribute createAttribute(Store store, String name, AttributeType type, String... values) {
        Attribute attribute = new Attribute();
        attribute.setStore(store);
        attribute.setName(name);
        attribute.setSlug(slug(name));
        attribute.setType(type);
        int order = 1;
        for (String spec : values) {
            String[] parts = spec.split("=", 2);
            AttributeValue value = new AttributeValue();
            value.setStore(store);
            value.setAttribute(attribute);
            value.setValue(parts[0]);
            value.setSlug(slug(parts[0]));
            value.setColorHex(parts.length > 1 ? parts[1] : null);
            value.setSortOrder(order++);
            attribute.getValues().add(value);
        }
        return attributeRepository.save(attribute);
    }

    /** El valor {@code value} del atributo, por su texto. */
    protected static AttributeValue valueOf(Attribute attribute, String value) {
        return attribute.getValues().stream().filter(v -> v.getValue().equals(value)).findFirst().orElseThrow();
    }

    /**
     * Etapa 1 por rubro. Una variante activa con sus valores, guardada como la deja el panel: los vínculos también en la
     * colección de la variante, y la variante en la del producto, para que la respuesta de la misma transacción las vea.
     */
    protected ProductVariation createVariation(Product product, String sku, BigDecimal price, int stock,
                                               AttributeValue... values) {
        ProductVariation variation = new ProductVariation();
        variation.setStore(product.getStore());
        variation.setProduct(product);
        variation.setSku(sku);
        variation.setPrice(price);
        variation.setStock(stock);
        variation.setActive(true);
        for (AttributeValue value : values) {
            ProductVariationAttribute link = new ProductVariationAttribute();
            link.setStore(product.getStore());
            link.setVariation(variation);
            link.setAttribute(value.getAttribute());
            link.setAttributeValue(value);
            variation.getAttributeAssignments().add(link);
        }
        ProductVariation saved = variationRepository.save(variation);
        product.getVariations().add(saved);
        return saved;
    }

    /** Etapa 2 por rubro. Una marca de la tienda, con el slug que le daría el panel. */
    protected Brand createBrand(Store store, String name) {
        return brandRepository.save(Brand.builder().store(store).name(name).slug(slug(name)).build());
    }

    /** Etapa 2 por rubro. Agrega una característica al final de las del producto, y lo guarda. */
    protected void addSpec(Product product, String name, String value) {
        product.getSpecs().add(ProductSpec.builder()
                .store(product.getStore())
                .product(product)
                .name(name)
                .value(value)
                .sortOrder(product.getSpecs().size() + 1)
                .build());
        productRepository.saveAndFlush(product);
    }

    // «Tamaño» → «tamano», como AttributeServiceImpl.slugOf.
    private static String slug(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").trim().toLowerCase()
                .replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }

    /**
     * Marks a store as not shipping at all. Since A7, a checkout is refused with 409 when the store
     *  ships, but no zone covers the address — which is every store that has no zones configured.
     * Tests that aren't about shipping (order totals, payment gateways, admin order CRUD) use this
     * so they don't each have to seed a zone, a method, and a rate. Tests that ARE about shipping
     * seed real ones instead — see ShippingCoverageTest.
     */
    protected void disableShipping(Store store) {
        setSetting(store, "shipping_enabled", "false");
    }

    protected void setSetting(Store store, String key, String value) {
        Setting setting = new Setting();
        setting.setStore(store);
        setting.setSettingKey(key);
        setting.setValue(value);
        settingRepository.save(setting);
    }

    /** PROD-18. Las filas de auditoría de una tienda, en orden; dentro de la transacción del test se ven. */
    protected List<AuditRows.Row> auditRows(Store store) {
        return AuditRows.forStore(jdbcTemplate, store.getId());
    }

    protected List<AuditRows.Row> auditRows(Store store, String action) {
        return AuditRows.forStore(jdbcTemplate, store.getId(), action);
    }

    protected AuditRows.Row auditRow(Store store, String action) {
        return AuditRows.single(jdbcTemplate, store.getId(), action);
    }

    protected String loginAdmin(Store store, User user) throws Exception {
        return login("/api/admin/auth/login", store, user.getEmail());
    }

    protected String loginCustomer(Store store, Customer customer) throws Exception {
        return login("/api/customer/auth/login", store, customer.getEmail());
    }

    /**
     * El mismo token que emitiría {@code /api/customer/auth/login}, acuñado sin pasar por el endpoint.
     *
     * <p>Hace falta donde el endpoint no está disponible: con las cuentas de comprador diferidas
     * (PROD-07) {@code loginCustomer} recibe un 404 y su {@code status().isOk()} falla, así que no hay
     * forma de obtener una credencial válida de cliente para comprobar que el resto de la superficie
     * también está apagada. Es la misma llamada que hace {@code AuthController} al iniciar sesión.
     */
    protected String customerToken(Store store, Customer customer) {
        return jwtService.generateToken(customer.getId(), customer.getEmail(), "CUSTOMER", store.getId(),
                List.of("ROLE_CUSTOMER"), customer.getTokenVersion());
    }

    private String login(String path, Store store, String email) throws Exception {
        String body = objectMapper.writeValueAsString(new java.util.HashMap<>() {{
            put("email", email);
            put("password", TEST_PASSWORD);
        }});
        MvcResult result = mockMvc.perform(post(path)
                        .header("Host", store.getSlug() + ".localhost")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return json.get("token").asText();
    }

    // Every test class using this base runs its own @BeforeEach through JUnit's normal
    // inheritance — this one is intentionally empty, kept as an extension point.
    @BeforeEach
    void baseSetUp() {
        // Confirms the test is actually running inside the expected active transaction —
        // fails loudly (instead of silently leaking fixtures) if that assumption ever breaks.
        if (!TestTransaction.isActive()) {
            throw new IllegalStateException("Expected an active test transaction");
        }
    }
}
