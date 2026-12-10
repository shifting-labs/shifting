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
import org.mockito.ArgumentCaptor;

import java.util.concurrent.ExecutorService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class TestModelCatalogStartupJob
{
    @Test
    void seedsCatalogsThenRefreshesThemOffTheStartupThread()
    {
        ModelCatalogs catalogs = mock(ModelCatalogs.class);

        ExecutorService executor = mock(ExecutorService.class);
        new ModelCatalogStartupJob(catalogs, executor).onApplicationReady();

        verify(catalogs).seedCatalogs();
        verify(catalogs, never()).refreshCatalogs();
        ArgumentCaptor<Runnable> refresh = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(refresh.capture());
        refresh.getValue().run();
        verify(catalogs).refreshCatalogs();
    }
}
