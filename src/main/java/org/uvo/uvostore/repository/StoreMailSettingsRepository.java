package org.uvo.uvostore.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.uvo.uvostore.entity.mail.StoreMailSettings;

/** V49. La clave es el id de la tienda: {@code findById(storeId)}. */
public interface StoreMailSettingsRepository extends JpaRepository<StoreMailSettings, Long> {
}
