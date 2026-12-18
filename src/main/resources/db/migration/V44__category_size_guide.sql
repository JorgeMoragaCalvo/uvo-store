-- Etapa 5 por rubro: la guia de tallas de una categoria (docs/plan-tienda-por-rubro.md, 6.1).
--
-- La guia es una imagen, y el texto la acompana: por eso no hay texto sin imagen. Una subcategoria sin guia usa la de su
-- categoria padre, y eso se resuelve al leer: aqui se guarda solo la propia.
--
-- size_guide_image es una clave de FileStorageService, igual que categories.image. La purga de una tienda cerrada
-- (CLAUDE.md) la lista entre los archivos por borrar.
ALTER TABLE categories ADD COLUMN size_guide_image VARCHAR;
ALTER TABLE categories ADD COLUMN size_guide_text VARCHAR(1000);

ALTER TABLE categories ADD CONSTRAINT categories_size_guide_text_needs_image
    CHECK (size_guide_text IS NULL OR size_guide_image IS NOT NULL);
