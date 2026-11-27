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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.composer.ComposerItem;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems.Kind;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/composer-items")
public class ComposerItemController
{
    private final ComposerItems items;

    public ComposerItemController(ComposerItems items)
    {
        this.items = requireNonNull(items, "items is null");
    }

    @GetMapping
    public List<ComposerItem> search(@RequestParam Kind kind, @RequestParam(defaultValue = "") String search, @RequestParam Optional<String> workspaceId)
    {
        return items.search(kind, search, workspaceId);
    }
}
