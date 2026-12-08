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
package io.github.shiftinglabs.shifting.app.process;

import io.github.shiftinglabs.shifting.app.process.impl.MacHostTools;

import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * The operating-system tools the backend runs that differ between systems. The macOS ones are the default; another
 * system's are a {@link ServiceLoader} provider on the class path.
 */
public interface HostTools
{
    HostTools CURRENT = ServiceLoader.load(HostTools.class, HostTools.class.getClassLoader()).findFirst().orElseGet(MacHostTools::new);

    /** An ID that changes each time the system starts; empty when the system does not say. */
    Optional<String> bootSessionId();

    /** The command that runs the command after it below the work the user waits on. */
    List<String> lowPriority();
}
