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
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFiles;
import jakarta.servlet.Filter;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.websocket.DeploymentException;
import jakarta.websocket.Extension;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ValveBase;
import org.apache.coyote.ActionCode;
import org.apache.coyote.InputBuffer;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.apache.tomcat.util.net.ApplicationBufferHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.context.ServletContextAware;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.Principal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;
import static java.lang.Math.toIntExact;
import static java.util.Objects.requireNonNull;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/**
 * Devices connect at {@code /v1/connect}, a standard Jakarta WebSocket endpoint on the embedded Tomcat, added once the server is up.
 * The commands run without it. Only the setup command prints a setup line, so it never goes to the server's logs.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
@EnableScheduling
public class SocketConfiguration
        implements ServletContextAware, SmartInitializingSingleton
{
    /**
     * Where a request says that part of what it sends is of use, false before it's read and true once the rest didn't come in time. Any other fails then,
     * so nobody takes half of it for the whole, with an answer at which the apps give up a file.
     */
    public static final String IN_PART = "shifting.in-part";
    private static final Logger log = LoggerFactory.getLogger(SocketConfiguration.class);
    private static final String PATH = "/v1/connect";
    /** How long Tomcat waits for the other side's answer to a close, in milliseconds, before it ends the connection by itself. */
    private static final String CLOSE_TIMEOUT = "org.apache.tomcat.websocket.SESSION_CLOSE_TIMEOUT";

    private final ServerSocket socket;
    private final Devices devices;
    private final Limits limits;
    private final ChatFiles files;
    private ServletContext servletContext;

    public SocketConfiguration(ServerSocket socket, Devices devices, Limits limits, ChatFiles files)
    {
        this.socket = requireNonNull(socket, "socket is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.limits = requireNonNull(limits, "limits is null");
        this.files = requireNonNull(files, "files is null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ready()
    {
        if (!devices.hasAdmin()) {
            log.info("Run 'shifting-server setup' in a private terminal to get the admin's setup line.");
        }
    }

    /**
     * Before the endpoint's own filter, so a connection past the limits never opens. What a web page sends isn't even counted: a browser names the
     * page it's from, or asks without wanting a connection, which no app does. Another site could keep its visitors' networks out that way.
     */
    @Bean
    public FilterRegistrationBean<Filter> connecting()
    {
        FilterRegistrationBean<Filter> filter = new FilterRegistrationBean<>((asked, response, chain) -> {
            HttpServletRequest request = (HttpServletRequest) asked;
            if (request.getHeader(HttpHeaders.ORIGIN) != null || !"websocket".equalsIgnoreCase(request.getHeader(HttpHeaders.UPGRADE))) {
                ((HttpServletResponse) response).setStatus(FORBIDDEN.value());
                return;
            }
            Optional<String> address = limits.address(request);
            if (socket.mayOpen(address)) {
                // A handshake hands on no address, but who someone is.
                chain.doFilter(new HttpServletRequestWrapper(request)
                {
                    @Override
                    public Principal getUserPrincipal()
                    {
                        return address.<Principal>map(from -> () -> from).orElse(null);
                    }
                }, response);
            }
            else {
                ((HttpServletResponse) response).setStatus(TOO_MANY_REQUESTS.value());
            }
        });
        filter.addUrlPatterns(PATH);
        return filter;
    }

    /**
     * Ends the connection of whoever is still sending what nothing here reads. Tomcat would wait a minute for the rest of it, so a few
     * hundred requests that never finish took every thread it has. The answer says so, or the proxy would send someone else's request there.
     * What something here does read has to come in time: whoever sends it byte by byte would keep a thread for hours.
     */
    @Bean
    public static WebServerFactoryCustomizer<TomcatServletWebServerFactory> unread(RemoteServerProperties properties)
    {
        return server -> {
            server.addConnectorCustomizers(connector -> {
                AbstractHttp11Protocol<?> http = (AbstractHttp11Protocol<?>) connector.getProtocolHandler();
                http.setDisableUploadTimeout(false);
                http.setConnectionUploadTimeout(toIntExact(properties.bodyTimeout().toMillis()));
            });
            server.addEngineValves(new Unread(properties.bodyTimeout()));
        };
    }

    private static final class Unread
            extends ValveBase
    {
        private final Duration wait;

        Unread(Duration wait)
        {
            super(true);
            this.wait = requireNonNull(wait, "wait is null");
        }

        @Override
        public void invoke(Request request, Response response)
                throws IOException, ServletException
        {
            org.apache.coyote.Request coyote = request.getCoyoteRequest();
            InputBuffer body = coyote.getInputBuffer();
            coyote.setInputBuffer(new Timed(body, wait, request));
            try {
                getNext().invoke(request, response);
                if (!request.isFinished()) {
                    if (!response.isCommitted()) {
                        response.setHeader("Connection", "close");
                    }
                    coyote.action(ActionCode.DISABLE_SWALLOW_INPUT, null);
                }
            }
            finally {
                coyote.setInputBuffer(body);
            }
        }
    }

    /**
     * What a request sends, which ends as if it broke off once it took longer than this in all, or where it is for whoever can use it {@link #IN_PART}.
     * Tomcat's own limit is for each read alone.
     */
    private static final class Timed
            implements InputBuffer
    {
        private final InputBuffer body;
        private final Duration wait;
        private final Request request;
        private long startedAt;

        Timed(InputBuffer body, Duration wait, Request request)
        {
            this.body = requireNonNull(body, "body is null");
            this.wait = requireNonNull(wait, "wait is null");
            this.request = requireNonNull(request, "request is null");
        }

        @Override
        public int doRead(ApplicationBufferHandler handler)
                throws IOException
        {
            if (startedAt == 0) {
                startedAt = System.nanoTime();
            }
            try {
                if (System.nanoTime() - startedAt > wait.toNanos()) {
                    throw new SocketTimeoutException("The rest of a request didn't come in time");
                }
                return body.doRead(handler);
            }
            catch (SocketTimeoutException late) {
                if (request.getAttribute(IN_PART) == null) {
                    throw late;
                }
                request.setAttribute(IN_PART, true);
                // Now, as the answer to what came may be out before anything looks at the rest.
                request.getResponse().setHeader("Connection", "close");
                return -1;
            }
        }

        @Override
        public int available()
        {
            return body.available();
        }
    }

    @Override
    public void setServletContext(ServletContext servletContext)
    {
        this.servletContext = servletContext;
    }

    @Override
    public void afterSingletonsInstantiated()
    {
        // No request comes in until this is done.
        files.sweep();
        ServerContainer container = (ServerContainer) servletContext.getAttribute(ServerContainer.class.getName());
        checkState(container != null, "The web server has no WebSocket container");
        ServerEndpointConfig endpoint = ServerEndpointConfig.Builder.create(ServerSocket.class, PATH)
                .configurator(new ServerEndpointConfig.Configurator()
                {
                    @Override
                    public <T> T getEndpointInstance(Class<T> type)
                    {
                        return type.cast(socket);
                    }

                    /** None: a kilobyte compressed can be a megabyte to read, and each connection's compressor takes more memory than the rest of it. */
                    @Override
                    public List<Extension> getNegotiatedExtensions(List<Extension> installed, List<Extension> requested)
                    {
                        return ImmutableList.of();
                    }

                    @Override
                    public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response)
                    {
                        Optional.ofNullable(request.getUserPrincipal()).ifPresent(address -> config.getUserProperties().put(ServerSocket.ADDRESS, address.getName()));
                    }
                })
                .build();
        endpoint.getUserProperties().put(CLOSE_TIMEOUT, 5_000L);
        try {
            container.addEndpoint(endpoint);
        }
        catch (DeploymentException failed) {
            throw new IllegalStateException("The connect endpoint could not be added", failed);
        }
    }
}
