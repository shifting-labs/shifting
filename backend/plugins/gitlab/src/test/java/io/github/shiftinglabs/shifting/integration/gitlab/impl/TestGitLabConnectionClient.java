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
package io.github.shiftinglabs.shifting.integration.gitlab.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingContributions;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;

class TestGitLabConnectionClient
{
    private final Map<String, String> responses = new ConcurrentHashMap<>();
    private HttpServer server;
    private HttpClient http;
    private HostingAccess access;

    @BeforeEach
    void setUp()
            throws IOException
    {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = responses.get(exchange.getRequestURI().toASCIIString());
            byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/gitlab";
        access = new HostingAccess(new HostingInstance(1, GITLAB, URI.create(base), URI.create(base + "/api/v4")), "token");
        http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @AfterEach
    void tearDown()
    {
        http.close();
        server.stop(0);
    }

    @Test
    void countsTheUsersOwnEventsPerDayLeavingOutMembershipAndEarlierDays()
    {
        responses.put("/gitlab/api/v4/user", """
                {"id":1,"username":"viewer","name":"","avatar_url":"https://gitlab.example.com/a.png","web_url":"https://gitlab.example.com/viewer"}
                """);
        responses.put("/gitlab/api/v4/events?after=2025-11-14&per_page=100&page=1", """
                [{"action_name":"pushed to","created_at":"2026-11-14T23:30:00.000Z"},
                 {"action_name":"opened","created_at":"2026-11-14T08:00:00.000Z"},
                 {"action_name":"joined","created_at":"2026-11-13T08:00:00.000Z"},
                 {"action_name":"commented on","created_at":"2026-11-13T08:00:00.000Z"},
                 {"action_name":"accepted","created_at":"2025-11-14T23:00:00.000Z"}]
                """);

        Optional<HostingContributions> contributions = new GitLabConnectionClient(http, new ObjectMapper(), GitLabRelease.CURRENT)
                .contributions(access, LocalDate.of(2025, 11, 15), ZoneOffset.ofHours(2));

        assertThat(contributions).contains(new HostingContributions("viewer", "https://gitlab.example.com/a.png", "https://gitlab.example.com/viewer",
                ImmutableMap.of(LocalDate.of(2025, 11, 15), 1, LocalDate.of(2026, 11, 13), 1, LocalDate.of(2026, 11, 14), 1, LocalDate.of(2026, 11, 15), 1)));
    }
}
