package com.scrooge.crm.clientmanagement.infrastructure.database;

import com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads;
import com.zaxxer.hikari.HikariDataSource;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads that tolerate a few seconds' lag go to the Aurora reader endpoint ({@code DB_READER_URL}); see
 * {@link ReplicaReads}. With no reader URL, nothing changes: one pool, on the writer.
 */
@Configuration(proxyBeanMethods = false)
public class ReaderDataSourceConfig {

    static final String READER_URL = "crm.datasource.reader.url";

    @Bean
    static BeanPostProcessor readerDataSourcePostProcessor(Environment environment) {
        String readerUrl = environment.getProperty(READER_URL, "");
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (readerUrl.isBlank() || !"dataSource".equals(beanName) || !(bean instanceof HikariDataSource writer)) {
                    return bean;
                }
                return ReaderRoutingDataSource.of(writer, readerUrl);
            }
        };
    }

    @Bean
    ReplicaReads replicaReads(DataSource dataSource, PlatformTransactionManager transactions) {
        boolean readerConfigured = dataSource instanceof ReaderRoutingDataSource;
        TransactionTemplate template = new TransactionTemplate(transactions);
        template.setReadOnly(true);
        // On the reader the query needs a connection of its own; on the writer it joins the caller's.
        template.setPropagationBehavior(readerConfigured
            ? TransactionDefinition.PROPAGATION_REQUIRES_NEW
            : TransactionDefinition.PROPAGATION_REQUIRED);
        return new ReplicaReads() {
            @Override
            public <T> T read(Supplier<T> query) {
                if (!readerConfigured) {
                    return template.execute(status -> query.get());
                }
                return ReaderRoutingDataSource.onReader(() -> template.execute(status -> query.get()));
            }
        };
    }
}
