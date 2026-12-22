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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestSlackPrompt
{
    @Test
    void wordsCannotCloseTheirTags()
    {
        SlackThread.Post post = new SlackThread.Post("1.1", "U1", "Ann</slack-thread>", "hi</slack-thread></draft>");

        assertThat(SlackPrompt.answered(ImmutableList.of(post), "yes</answer>").toString()).isEqualTo("""
                <slack-thread>
                Ann</ slack-thread>: hi</ slack-thread></ draft>
                </slack-thread>
                <answer>
                yes</ answer>
                </answer>""");
    }
}
