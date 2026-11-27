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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AppSettingEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AppSettingJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteAppSettingsStore
        implements AppSettingsStore
{
    private final AppSettingJpaRepository repository;

    public SqliteAppSettingsStore(AppSettingJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> get(String key)
    {
        return repository.findById(requireKey(key)).map(AppSettingEntity::getValue);
    }

    @Override
    @Transactional
    public void put(String key, String value)
    {
        requireNonNull(value, "value is null");
        AppSettingEntity entity = repository.findById(requireKey(key)).orElseGet(() -> new AppSettingEntity(key, value));
        entity.setValue(value);
        repository.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> keys(String prefix)
    {
        return keys(prefix, "");
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> keys(String prefix, String suffix)
    {
        return ImmutableList.copyOf(repository.findKeys(escapeLike(requireKey(prefix)) + "%", suffix));
    }

    private static String escapeLike(String text)
    {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    @Transactional
    public void delete(String key)
    {
        repository.deleteById(requireKey(key));
    }

    private static String requireKey(String key)
    {
        requireNonNull(key, "key is null");
        checkText(key, "key");
        return key;
    }
}
