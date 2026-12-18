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

import io.github.shiftinglabs.shifting.app.memory.MemoryLearning;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** The daily cap on the input tokens daily learning may use across workspaces, and what today's runs used. Nothing here starts a run. */
@RestController
@RequestMapping("/api/memory/daily-learning")
public class DailyLearningController
{
    private final MemoryLearning learning;

    public DailyLearningController(MemoryLearning learning)
    {
        this.learning = requireNonNull(learning, "learning is null");
    }

    @GetMapping
    public MemoryLearning.Daily daily()
    {
        return learning.daily();
    }

    @PutMapping
    public MemoryLearning.Daily save(@RequestBody CapRequest request)
    {
        return learning.saveCap(request.cap());
    }

    public record CapRequest(Long cap)
    {
        public CapRequest
        {
            checkArgument(cap != null, "cap is required");
        }
    }
}
