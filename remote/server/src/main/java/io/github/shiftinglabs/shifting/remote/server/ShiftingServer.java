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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.impl.ApplePushes;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static java.util.concurrent.CompletableFuture.completedFuture;

/** The Shifting Remote server: with no arguments it serves; {@link Commands} manage it. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ShiftingServer
{
    public static void main(String[] args)
            throws IOException
    {
        Files.createDirectories(Path.of(System.getenv().getOrDefault("SHIFTING_SERVER_DATA", "./data")));
        // Anything but an option is meant as a command: a mistyped one, or --help, hears which there are, instead of starting a second server.
        if (args.length > 0 && (!args[0].startsWith("--") || args[0].equals("--help"))) {
            int status;
            try (ConfigurableApplicationContext context = new SpringApplicationBuilder(ShiftingServer.class)
                    .web(WebApplicationType.NONE)
                    .logStartupInfo(false)
                    .properties("logging.level.root=WARN")
                    .run()) {
                status = context.getBean(Commands.class).run(args, System.out);
            }
            System.exit(status);
        }
        SpringApplication.run(ShiftingServer.class, args);
    }

    @Bean
    Clock clock()
    {
        return Clock.systemUTC();
    }

    /**
     * Apple's push service when this server holds Apple's push key. Without it every push fails: phones get iCloud's alerts, chat
     * messages only while the app is open, and Live Activities change only then too.
     */
    @Bean
    Pushes pushes(RemoteServerProperties properties, Devices devices, Clock clock)
    {
        if (!properties.pushes()) {
            return new Pushes()
            {
                @Override
                public CompletableFuture<Boolean> alert(PushToken to, Envelope envelope)
                {
                    return completedFuture(false);
                }

                @Override
                public CompletableFuture<Boolean> chat(UUID phoneId, PushToken to, Chats.Alert alert)
                {
                    return completedFuture(false);
                }

                @Override
                public CompletableFuture<Boolean> activity(PushToken to, ActivityUpdate update)
                {
                    return completedFuture(false);
                }
            };
        }
        return new ApplePushes(ApplePushes.readKey(Path.of(properties.apnsKeyFile())), properties.apnsKeyId(), properties.apnsTeamId(), ApplePushes.APPLE,
                Duration.ofSeconds(5), devices::dropPushToken, devices::dropActivityToken, clock);
    }
}
