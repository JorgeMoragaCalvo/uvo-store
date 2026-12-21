package org.uvo.uvostore.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Reemplaza el {@code transactionManager} que arma Spring Boot ({@code JpaBaseConfiguration}, que se retira al ver
 * este) por {@link ReleasingJpaTransactionManager}, con los mismos customizers ({@code spring.transaction.*}).
 */
@Configuration(proxyBeanMethods = false)
public class TransactionManagerConfig {

    @Bean
    public PlatformTransactionManager transactionManager(ObjectProvider<TransactionManagerCustomizers> customizers) {
        ReleasingJpaTransactionManager transactionManager = new ReleasingJpaTransactionManager();
        customizers.ifAvailable(c -> c.customize(transactionManager));
        return transactionManager;
    }
}
