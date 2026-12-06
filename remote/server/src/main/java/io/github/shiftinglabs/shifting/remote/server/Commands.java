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
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.collect.ImmutableSet;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.util.Set;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** {@code shifting-server invite}, {@code devices} and {@code remove <id>}, run beside the server against the same database. */
@Component
public class Commands
{
    public static final Set<String> NAMES = ImmutableSet.of("invite", "devices", "remove");

    private final Devices devices;
    private final RemoteServerProperties properties;

    public Commands(Devices devices, RemoteServerProperties properties)
    {
        this.devices = requireNonNull(devices, "devices is null");
        this.properties = requireNonNull(properties, "properties is null");
    }

    /** Runs one command and returns its exit status. */
    public int run(String[] arguments, PrintStream out)
    {
        switch (arguments[0]) {
            case "invite" -> {
                // The line a Mac's Settings → Remote takes: this server and a one-time code, good for 15 minutes.
                out.println(properties.host() + "/" + devices.invite());
                return 0;
            }
            case "devices" -> {
                devices.describe().forEach(out::println);
                return 0;
            }
            case "remove" -> {
                UUID id;
                try {
                    id = UUID.fromString(arguments.length == 2 ? arguments[1] : "");
                }
                catch (IllegalArgumentException invalid) {
                    out.println("Usage: shifting-server remove <device id from shifting-server devices>");
                    return 2;
                }
                boolean removed = devices.remove(id);
                out.println(removed ? "Removed " + id : "No device " + id);
                return removed ? 0 : 1;
            }
            default -> {
                out.println("Usage: shifting-server [invite | devices | remove <id>]");
                return 2;
            }
        }
    }
}
