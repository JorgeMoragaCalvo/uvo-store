package org.uvo.uvostore.catalog;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.uvo.uvostore.entity.catalog.Attribute;
import org.uvo.uvostore.entity.catalog.Category;
import org.uvo.uvostore.entity.catalog.Product;
import org.uvo.uvostore.entity.catalog.ProductVariation;
import org.uvo.uvostore.entity.catalog.enums.AttributeType;
import org.uvo.uvostore.entity.tenant.Store;
import org.uvo.uvostore.support.IntegrationTestSupport;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Etapa 3 por rubro. Qué productos salen con cada filtro de la tienda: varias opciones se suman dentro de un filtro y los
 * filtros se combinan entre sí, y los atributos los tiene que cumplir una misma variante.
 */
class ProductFilterTest extends IntegrationTestSupport {

    private static final BigDecimal PRICE = BigDecimal.valueOf(9990);

    private Store store;
    private Category category;
    private Attribute talla;
    private Attribute color;

    @BeforeEach
    void storeWithAttributes() {
        store = createStore("filtros");
        category = createCategory(store, "Ropa");
        talla = createAttribute(store, "Talla", AttributeType.BUTTON, "S", "M", "L");
        color = createAttribute(store, "Color", AttributeType.SWATCH, "Rojo=#d32f2f", "Azul=#1565c0");
    }

    @Test
    @DisplayName("«Talla M» con «Color Azul» exige esa combinación en una misma variante activa")
    void attributesMustMeetInTheSameVariant() throws Exception {
        Product conAzulM = shirt("Con azul M");
        variant(conAzulM, "Azul", "M", 3);
        // Tiene una M y tiene algo azul, pero no una M azul.
        Product cruzada = shirt("Cruzada");
        variant(cruzada, "Rojo", "M", 3);
        variant(cruzada, "Azul", "S", 3);
        Product retirada = shirt("Retirada");
        variant(retirada, "Azul", "M", 3).setActive(false);
        variant(retirada, "Rojo", "S", 3);
        productRepository.flush();

        expect(search("attr", "talla:m", "attr", "color:azul"), conAzulM);
        expect(search("attr", "talla:m"), conAzulM, cruzada);
        expect(search("attr", "color:azul"), conAzulM, cruzada);
        // Dentro de un filtro, «o».
        expect(search("attr", "talla:m", "attr", "talla:s"), conAzulM, cruzada, retirada);
    }

    @Test
    @DisplayName("Con «Solo en stock» o «En oferta», lo cumple la misma variante que tiene la talla y el color")
    void stockAndSaleApplyToTheChosenVariant() throws Exception {
        Product agotadaEnAzul = shirt("Agotada en azul");
        variant(agotadaEnAzul, "Azul", "M", 0);
        variant(agotadaEnAzul, "Rojo", "M", 5).setCompareAtPrice(BigDecimal.valueOf(14990));
        Product azul = shirt("Azul disponible");
        variant(azul, "Azul", "M", 2).setCompareAtPrice(BigDecimal.valueOf(14990));
        productRepository.flush();

        expect(search("attr", "color:azul"), agotadaEnAzul, azul);
        expect(search("attr", "color:azul", "in_stock", "true"), azul);
        expect(search("attr", "color:rojo", "in_stock", "true"), agotadaEnAzul);
        expect(search("attr", "color:azul", "on_sale", "true"), azul);
        expect(search("in_stock", "true"), agotadaEnAzul, azul);
    }

    @Test
    @DisplayName("El precio se compara con el que muestra la tarjeta: el de oferta solo mientras la oferta rige")
    void priceFiltersUseTheCurrentPrice() throws Exception {
        Instant now = Instant.now();
        Product rebajado = onSale("Rebajado", 7000, null, null);
        Product enFechas = onSale("En fechas", 7000, now.minus(1, ChronoUnit.DAYS), now.plus(1, ChronoUnit.DAYS));
        Product vencida = onSale("Oferta vencida", 7000, null, now.minus(1, ChronoUnit.DAYS));
        Product futura = onSale("Oferta futura", 7000, now.plus(1, ChronoUnit.DAYS), null);
        Product apagada = onSale("Oferta apagada", 7000, null, null);
        apagada.setOnSale(false);
        Product sinPrecio = onSale("Oferta sin precio", 7000, null, null);
        sinPrecio.setSalePrice(null);
        Product normal = createProduct(store, category, "Normal", BigDecimal.valueOf(10000));
        // Con variantes: el precio de la tarjeta es el de la más barata, no el que se tacha.
        Product variable = shirt("Variable");
        variable.setPrice(BigDecimal.valueOf(6000));
        createVariation(variable, "VAR-M", BigDecimal.valueOf(6000), 3, valueOf(talla, "M"))
                .setCompareAtPrice(BigDecimal.valueOf(12000));
        productRepository.flush();

        expect(search("max_price", "8000"), rebajado, enFechas, variable);
        expect(search("min_price", "8000"), vencida, futura, apagada, sinPrecio, normal);
        // Los límites entran.
        expect(search("min_price", "7000", "max_price", "7000"), rebajado, enFechas);
        expect(search("min_price", "7000", "max_price", "10000"), rebajado, enFechas, vencida, futura, apagada,
                sinPrecio, normal);
        expect(search("on_sale", "true", "max_price", "8000"), rebajado, enFechas, variable);
    }

    @Test
    @DisplayName("El orden por precio usa el de la tarjeta, y a igual precio no repite ni pierde productos entre páginas")
    void priceSortUsesTheCurrentPrice() throws Exception {
        Product caro = createProduct(store, category, "Caro", BigDecimal.valueOf(12000));
        Product rebajado = onSale("Rebajado", 7000, null, null);
        Product medio = createProduct(store, category, "Medio", BigDecimal.valueOf(8000));
        Product vencida = onSale("Oferta vencida", 5000, null, Instant.now().minus(1, ChronoUnit.DAYS));
        Product variable = shirt("Variable");
        variable.setPrice(BigDecimal.valueOf(6000));
        createVariation(variable, "VAR-M", BigDecimal.valueOf(6000), 3, valueOf(talla, "M"));
        productRepository.flush();

        expectInOrder(search("sort_by", "price", "sort_order", "asc"), variable, rebajado, medio, vencida, caro);
        expectInOrder(search("sort_by", "price", "sort_order", "desc"), caro, vencida, medio, rebajado, variable);
        // Junto con el filtro de precio, y paginado.
        expectInOrder(search("sort_by", "price", "sort_order", "asc", "max_price", "8000"), variable, rebajado, medio);
        expectInOrder(search("sort_by", "price", "sort_order", "asc", "per_page", "2", "page", "2"), medio, vencida)
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.number").value(1));

        Product gemelo = createProduct(store, category, "Gemelo", BigDecimal.valueOf(12000));
        expectInOrder(search("sort_by", "price", "sort_order", "desc", "per_page", "1", "page", "1"), gemelo);
        expectInOrder(search("sort_by", "price", "sort_order", "desc", "per_page", "1", "page", "2"), caro);
    }

    @Test
    @DisplayName("Los conteos de las opciones usan el mismo precio que el listado")
    void facetCountsUseTheCurrentPrice() throws Exception {
        Product rebajado = onSale("Rebajado", 7000, null, null);
        rebajado.setBrand(createBrand(store, "Nike"));
        Product normal = createProduct(store, category, "Normal", BigDecimal.valueOf(10000));
        normal.setBrand(createBrand(store, "Adidas"));
        productRepository.flush();

        mockMvc.perform(get("/api/v1/products/facets").param("max_price", "8000").header("Host", hostHeader(store)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.brands.length()").value(1))
                .andExpect(jsonPath("$.brands[0].key").value("nike"))
                .andExpect(jsonPath("$.brands[0].count").value(1));
    }

    @Test
    @DisplayName("Varias marcas se suman, y una marca con una característica se combinan")
    void brandsAddUpAndCombineWithSpecs() throws Exception {
        Product nike = simple("Nike algodon");
        nike.setBrand(createBrand(store, "Nike"));
        addSpec(nike, "Material", "Algodón");
        Product adidas = simple("Adidas lino");
        adidas.setBrand(createBrand(store, "Adidas"));
        addSpec(adidas, "Material", "Lino");
        Product puma = simple("Puma algodon");
        puma.setBrand(createBrand(store, "Puma"));
        addSpec(puma, "Material", "Algodón");

        expect(search("brand", "nike", "brand", "adidas"), nike, adidas);
        expect(search("brand", "nike", "brand", "adidas", "spec", "material:algodon"), nike);
        expect(search("spec", "material:algodon", "spec", "material:lino"), nike, adidas, puma);
        expect(search("brand", "nike", "search", "puma"));
    }

    @Test
    @DisplayName("Dos características distintas se exigen las dos; la segunda no se conforma con la primera")
    void differentSpecsAreAllRequired() throws Exception {
        Product ambas = simple("Ambas");
        addSpec(ambas, "Material", "Algodón");
        addSpec(ambas, "Origen", "Chile");
        Product una = simple("Una");
        addSpec(una, "Material", "Algodón");
        // El valor buscado, pero en otra característica.
        Product cruzada = simple("Cruzada");
        addSpec(cruzada, "Material", "Algodón");
        addSpec(cruzada, "Destino", "Chile");

        expect(search("spec", "material:algodon", "spec", "origen:chile"), ambas);
    }

    @Test
    @DisplayName("Las tildes, mayúsculas y espacios no cuentan; la coma y los signos del valor sí")
    void valuesMatchWithoutAccentsButKeepTheirSigns() throws Exception {
        Product tilde = simple("Con tilde");
        addSpec(tilde, "Matérial", "ALGODÓN  Orgánico");
        Product sinTilde = simple("Sin tilde");
        addSpec(sinTilde, "material", "algodon organico");
        Product medida = simple("Cable");
        addSpec(medida, "Diámetro", "2,5 mm");
        Product otraMedida = simple("Cable grueso");
        addSpec(otraMedida, "Diámetro", "5 mm");
        Product eficiente = simple("Eficiente");
        addSpec(eficiente, "Eficiencia", "A+++");
        Product comun = simple("Comun");
        addSpec(comun, "Eficiencia", "A");

        expect(search("spec", "material:algodon organico"), tilde, sinTilde);
        expect(search("spec", "Material:Algodón Orgánico"), tilde, sinTilde);
        // Una sola vez el parámetro: es cuando Spring lo separaba por la coma.
        expect(search("spec", "diametro:2,5 mm"), medida);
        expect(search("spec", "eficiencia:a+++"), eficiente);
        expect(search("spec", "eficiencia:a"), comun);
    }

    @Test
    @DisplayName("Entrar a una categoría muestra también sus subcategorías activas, a cualquier profundidad")
    void aCategoryIncludesItsActiveSubcategories() throws Exception {
        Category poleras = child(category, "Poleras", true);
        Category mangaLarga = child(poleras, "Manga larga", true);
        Category ocultas = child(category, "Ocultas", false);
        Category bajoOcultas = child(ocultas, "Bajo ocultas", true);
        Category aparte = createCategory(store, "Hogar");
        Product enRopa = in(category, "En ropa");
        Product enPoleras = in(poleras, "En poleras");
        Product enMangaLarga = in(mangaLarga, "En manga larga");
        in(ocultas, "En ocultas");
        in(bajoOcultas, "Bajo ocultas");
        in(aparte, "En hogar");

        expect(search("category", category.getSlug()), enRopa, enPoleras, enMangaLarga);
        expect(search("category", poleras.getSlug()), enPoleras, enMangaLarga);
        expect(search("category", mangaLarga.getSlug()), enMangaLarga);
        expect(search("category", "no-existe"));
    }

    @Test
    @DisplayName("El panel sigue filtrando por la categoría exacta")
    void thePanelFiltersByTheExactCategory() throws Exception {
        Product enRopa = in(category, "En ropa");
        in(child(category, "Poleras", true), "En poleras");
        String token = loginAdmin(store, createAdmin(store, "filtros"));

        expect(mockMvc.perform(get("/api/admin/products").param("categoryId", String.valueOf(category.getId()))
                .header("Host", hostHeader(store)).header("Authorization", "Bearer " + token)), enRopa);
    }

    @Test
    @DisplayName("Lo que no existe no encuentra nada, y lo vacío o mal escrito se ignora")
    void unknownOptionsFindNothingAndMalformedOnesAreIgnored() throws Exception {
        Product polera = shirt("Polera");
        variant(polera, "Azul", "M", 3);
        addSpec(polera, "Material", "Algodón");

        for (String[] unknown : new String[][]{
                {"attr", "talla:xxl"}, {"attr", "voltaje:220"}, {"spec", "material:lana"}, {"brand", "no-existe"}}) {
            expect(search(unknown));
        }
        expect(search("attr", "talla", "spec", "material:", "spec", ":algodon", "brand", ""), polera);
        // Un valor que no existe no estorba al que sí.
        expect(search("attr", "talla:m", "attr", "talla:xxl"), polera);
    }

    @Test
    @DisplayName("Más de 50 opciones, o más de 20 filtros distintos, es un 400 con un mensaje claro")
    void tooManyOptionsAreRejected() throws Exception {
        String[] options = new String[51];
        Arrays.setAll(options, i -> "marca-" + i);
        String[] groups = new String[21];
        Arrays.setAll(groups, i -> "dato-" + i + ":x");

        for (String path : new String[]{"/api/v1/products", "/api/v1/products/facets"}) {
            mockMvc.perform(get(path).param("brand", options).header("Host", hostHeader(store)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(containsString("demasiados filtros")));
            mockMvc.perform(get(path).param("spec", groups).header("Host", hostHeader(store)))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get(path).param("brand", Arrays.copyOf(options, 50)).header("Host", hostHeader(store)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("Los productos de otra tienda no salen, aunque tengan la misma marca, talla, característica o categoría")
    void anotherStoresProductsAreNotFound() throws Exception {
        Store other = createStore("filtros-otra");
        Category foreignCategory = createCategory(other, "Ropa");
        Product foreign = createVariableProduct(other, foreignCategory, "Ajena");
        foreign.setBrand(createBrand(other, "Nike"));
        createVariation(foreign, "AJENA-M", PRICE, 3,
                valueOf(createAttribute(other, "Talla", AttributeType.BUTTON, "M"), "M"));
        addSpec(foreign, "Material", "Algodón");

        for (String[] filter : new String[][]{{"brand", "nike"}, {"attr", "talla:m"}, {"spec", "material:algodon"},
                {"category", foreignCategory.getSlug()}}) {
            expect(search(filter));
        }
    }

    // --- fixtures ----------------------------------------------------------------------------------

    private Product shirt(String name) {
        return createVariableProduct(store, category, name);
    }

    private ProductVariation variant(Product product, String colorValue, String size, int stock) {
        return createVariation(product, "SKU-" + nextSeq(), PRICE, stock, valueOf(color, colorValue), valueOf(talla, size));
    }

    private Product simple(String name) {
        return createProduct(store, category, name, PRICE);
    }

    /** Un simple de $10.000 con la oferta encendida. */
    private Product onSale(String name, long salePrice, Instant startsAt, Instant endsAt) {
        Product product = createProduct(store, category, name, BigDecimal.valueOf(10000));
        product.setOnSale(true);
        product.setSalePrice(BigDecimal.valueOf(salePrice));
        product.setSaleStartsAt(startsAt);
        product.setSaleEndsAt(endsAt);
        return product;
    }

    private Product in(Category where, String name) {
        return createProduct(store, where, name, PRICE);
    }

    private Category child(Category parent, String name, boolean active) {
        Category child = createCategory(store, name);
        child.setParent(parent);
        child.setActive(active);
        return categoryRepository.saveAndFlush(child);
    }

    private ResultActions search(String... namesAndValues) throws Exception {
        var request = get("/api/v1/products").header("Host", hostHeader(store));
        for (int i = 0; i < namesAndValues.length; i += 2) {
            request.param(namesAndValues[i], namesAndValues[i + 1]);
        }
        return mockMvc.perform(request);
    }

    private static ResultActions expectInOrder(ResultActions result, Product... products) throws Exception {
        return result.andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].slug").value(contains(
                        Arrays.stream(products).map(Product::getSlug).toArray())));
    }

    private static void expect(ResultActions result, Product... products) throws Exception {
        result.andExpect(status().isOk());
        if (products.length == 0) {
            result.andExpect(jsonPath("$.content").value(empty()));
            return;
        }
        result.andExpect(jsonPath("$.totalElements").value(products.length))
                .andExpect(jsonPath("$.content[*].slug").value(containsInAnyOrder(
                        Arrays.stream(products).map(Product::getSlug).toArray())));
    }
}
