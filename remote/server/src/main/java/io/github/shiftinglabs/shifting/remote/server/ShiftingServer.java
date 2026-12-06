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

/** The Shifting Remote server: with no arguments it serves; {@code invite}, {@code devices} or {@code remove <id>} manage it. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ShiftingServer
{
    public static void main(String[] args)
            throws IOException
    {
        Files.createDirectories(Path.of(System.getenv().getOrDefault("SHIFTING_SERVER_DATA", "./data")));
        if (args.length > 0 && Commands.NAMES.contains(args[0])) {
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
}
