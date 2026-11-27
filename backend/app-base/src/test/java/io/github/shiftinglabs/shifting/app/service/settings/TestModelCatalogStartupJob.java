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
package io.github.shiftinglabs.shifting.app.service.settings;

import org.junit.jupiter.api.Test;

import java.util.concurrent.Executors;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

class TestModelCatalogStartupJob
{
    @Test
    void seedsCatalogsThenRefreshesThemOffTheStartupThread()
    {
        ModelCatalogs catalogs = mock(ModelCatalogs.class);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            new ModelCatalogStartupJob(catalogs, executor).onApplicationReady();

            verify(catalogs).seedCatalogs();
            verify(catalogs, timeout(5_000)).refreshCatalogs();
        }
    }
}
