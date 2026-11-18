/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.bytequay.persistence.sqlite.config;

import com.bytequay.persistence.sqlite.converter.JsonColumns;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.zaxxer.hikari.HikariDataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.format.jackson.JacksonJsonFormatMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@ComponentScan("com.bytequay.persistence.sqlite")
@EntityScan("com.bytequay.persistence.sqlite")
@EnableJpaRepositories("com.bytequay.persistence.sqlite")
public class SqlitePersistenceConfiguration
{
    /** Readers beside the one writer; each holds its own page cache. */
    private static final int READERS = 4;

    /**
     * Every write, and every read outside a read-only transaction, uses this one connection, as the whole backend did before:
     * writes never race, which an eight-connection pool once turned into SQLITE_BUSY errors.
     */
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource writeDataSource(DataSourceProperties properties)
    {
        return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    }

    /**
     * Read-only transactions read here, beside the writer: WAL lets them read while it writes, and a query_only connection can never take
     * the write lock, so a write that strays into a read-only transaction fails instead of racing.
     */
    @Bean
    HikariDataSource readDataSource(DataSourceProperties properties)
    {
        HikariDataSource readers = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        readers.setPoolName("ByteQuayReadPool");
        readers.setMaximumPoolSize(READERS);
        readers.setMinimumIdle(1);
        readers.setConnectionInitSql("PRAGMA query_only = 1");
        return readers;
    }

    /** The two pools behind one data source, chosen by whether the transaction asking is read-only. */
    @Bean
    @Primary
    DataSource dataSource(@Qualifier("writeDataSource") DataSource writer, @Qualifier("readDataSource") DataSource readers)
    {
        AbstractRoutingDataSource routing = new AbstractRoutingDataSource()
        {
            @Override
            protected Object determineCurrentLookupKey()
            {
                return TransactionSynchronizationManager.isCurrentTransactionReadOnly();
            }
        };
        routing.setTargetDataSources(ImmutableMap.<Object, Object>of(true, readers, false, writer));
        routing.setDefaultTargetDataSource(writer);
        routing.afterPropertiesSet();
        // Spring marks a transaction read-only only after it begins, so the connection is taken at the first statement, when it can tell.
        return new LazyConnectionDataSourceProxy(routing);
    }

    @Bean
    HibernatePropertiesCustomizer schemaCleanup()
    {
        return properties -> properties.put(JpaSettings.INTEGRATOR_PROVIDER, (IntegratorProvider) () -> ImmutableList.of(new SqliteSchemaCleanup()));
    }

    @Bean
    HibernatePropertiesCustomizer jsonColumns()
    {
        return properties -> properties.put(AvailableSettings.JSON_FORMAT_MAPPER, new JacksonJsonFormatMapper(JsonColumns.mapper()));
    }

    /**
     * Hibernate's default UTC Instant type reads every timestamp through one static Calendar, which sqlite-jdbc sets and then reads back,
     * so parallel readers swapped values between rows. Plain TIMESTAMP reads the same stored epoch milliseconds without a shared Calendar.
     */
    @Bean
    HibernatePropertiesCustomizer instantColumns()
    {
        return properties -> properties.put(AvailableSettings.PREFERRED_INSTANT_JDBC_TYPE, SqlTypes.TIMESTAMP);
    }
}
