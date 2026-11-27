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
package io.github.shiftinglabs.shifting.app.discussion;

import java.time.Instant;
import java.util.Optional;

/** A reply waiting out its hold, and the reviewer comment it answers when that comment is still the thread's latest. */
public record HeldReply(long commentId, Optional<String> author, Optional<String> comment, Optional<String> url, String reply, boolean fixed, Instant postAt) {}
