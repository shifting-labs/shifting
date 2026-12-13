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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSlackController
{
    @Test
    void takesAThreadsCardAndAChannelsCatchUp()
    {
        assertThatCode(() -> new SlackController.CardRequest("slack:C0RELEASE:1797000000.000100")).doesNotThrowAnyException();
        assertThatCode(() -> new SlackController.CardRequest("slack:C0RELEASE:catchup")).doesNotThrowAnyException();
        assertThatThrownBy(() -> new SlackController.CardRequest("slack:C0RELEASE:later")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SlackController.CardRequest(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
