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
package io.github.shiftinglabs.shifting.remote.server.impl;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Hands out the database's one connection in the order it was asked for. Its pool gives it first to whoever just had it, so a device that reads
 * one thing after another would let nobody in between.
 */
final class FairDataSource
        extends DelegatingDataSource
{
    /** Held while waiting for the connection, so only the first in line asks the pool for it. */
    private final Lock line = new ReentrantLock(true);

    private FairDataSource(DataSource pool)
    {
        super(pool);
    }

    @Override
    public Connection getConnection()
            throws SQLException
    {
        line.lock();
        try {
            return super.getConnection();
        }
        finally {
            line.unlock();
        }
    }

    /** Puts it in front of the pool that Spring makes. */
    @Component
    static class InFront
            implements BeanPostProcessor
    {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name)
        {
            return bean instanceof DataSource pool ? new FairDataSource(pool) : bean;
        }
    }
}
