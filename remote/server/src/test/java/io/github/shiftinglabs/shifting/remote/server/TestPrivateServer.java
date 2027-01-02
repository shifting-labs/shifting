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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Changes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ChangesAsked;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;

/** A server on a private address: nothing stands in front of it, so whoever is on its network reaches it as they like. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.hello-timeout=30s",
        "shifting.server.tick=100"})
@Import(TestServerSocket.StandIns.class)
class TestPrivateServer
{
    private static final String JANE = "jane@example.com";
    /** More than the web server has threads, and more connections than there may be of nobody it knows. */
    private static final int MANY = 600;
    @TempDir
    private static Path data;

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("SHIFTING_SERVER_DATA", data::toString);
    }

    @Test
    void oneComputerKeepsNobodyElseOut()
            throws Exception
    {
        TestDevice jane = new TestDevice().connect(port);
        jane.join(devices.invite(Optional.empty(), JANE, Optional.empty()).orElseThrow().code(), TestServerSocket.HOST);
        List<Socket> held = new ArrayList<>();
        try {
            // Forms that never end, on a page this server doesn't have: each is answered before any of it is read.
            for (int index = 0; index < MANY; index++) {
                held.add(sends("""
                        POST /register HTTP/1.1\r
                        Host: localhost\r
                        Sec-Fetch-Site: same-origin\r
                        Content-Type: application/x-www-form-urlencoded\r
                        Content-Length: 4000\r
                        \r
                        code="""));
            }
            for (Socket form : held) {
                assertThat(status(form)).contains(" 404");
            }
            UUID book = UUID.randomUUID();
            jane.send(new ChangesAsked(book, 0));
            assertThat(jane.next()).isEqualTo(new Changes(book, 0, 0, ImmutableList.of()));

            // Connections that say nothing count against the computer they come from.
            int open = 0;
            for (int index = 0; index < MANY; index++) {
                Socket silent = sends("""
                        GET /v1/connect HTTP/1.1\r
                        Host: localhost\r
                        Upgrade: websocket\r
                        Connection: Upgrade\r
                        Sec-WebSocket-Version: 13\r
                        Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r
                        \r
                        """);
                held.add(silent);
                open += status(silent).contains(" 101") ? 1 : 0;
            }
            // A minute may begin in between, and count anew.
            assertThat(open).isBetween(Limits.STRANGERS_A_MINUTE, 2 * Limits.STRANGERS_A_MINUTE);
            assertThat(jane.twin().connect(port).greet(TestServerSocket.HOST)).isNotNull();
            TestDevice next = new TestDevice().connect(port);
            assertThat(next.ask(JANE, true, TestServerSocket.HOST)).isInstanceOf(Request.class);
            assertThat(devices.account(devices.admitted(jane.id).orElseThrow().accountId()).orElseThrow().waiting()).singleElement()
                    .satisfies(waiting -> assertThat(waiting.address()).contains("127.0.0.1"));
        }
        finally {
            for (Socket socket : held) {
                socket.close();
            }
        }
    }

    /** From another address than the devices here have. */
    private Socket sends(String text)
            throws IOException
    {
        Socket socket = new Socket("::1", port);
        socket.setSoTimeout(30_000);
        socket.getOutputStream().write(text.getBytes(ISO_8859_1));
        return socket;
    }

    private static String status(Socket socket)
            throws IOException
    {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), ISO_8859_1)).readLine();
    }
}
