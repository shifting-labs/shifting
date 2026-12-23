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
import jakarta.servlet.Filter;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.websocket.DeploymentException;
import jakarta.websocket.Extension;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.context.ServletContextAware;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/**
 * Devices connect at {@code /v1/connect}, a standard Jakarta WebSocket endpoint on the embedded Tomcat, added once the server is up.
 * The commands run without it. While the server has no admin, each start logs a new setup line for the admin's Mac.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
@EnableScheduling
public class SocketConfiguration
        implements ServletContextAware, SmartInitializingSingleton
{
    private static final Logger log = LoggerFactory.getLogger(SocketConfiguration.class);
    private static final String PATH = "/v1/connect";
    /** How long Tomcat waits for the other side's answer to a close, in milliseconds, before it ends the connection by itself. */
    private static final String CLOSE_TIMEOUT = "org.apache.tomcat.websocket.SESSION_CLOSE_TIMEOUT";

    private final ServerSocket socket;
    private final RemoteServerProperties properties;
    private final Devices devices;
    private final SetupLine setupLine;
    private ServletContext servletContext;

    public SocketConfiguration(ServerSocket socket, RemoteServerProperties properties, Devices devices, SetupLine setupLine)
    {
        this.socket = requireNonNull(socket, "socket is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.setupLine = requireNonNull(setupLine, "setupLine is null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ready()
    {
        if (!devices.hasAdmin()) {
            log.info("Set up this server: on the admin's Mac, in Settings → Remote server, paste {}", setupLine.line(devices.setupCode()));
        }
    }

    /** Before the endpoint's own filter, so a connection past the limits never opens. */
    @Bean
    public FilterRegistrationBean<Filter> connecting()
    {
        FilterRegistrationBean<Filter> filter = new FilterRegistrationBean<>((request, response, chain) -> {
            if (socket.mayOpen(address(Collections.list(((HttpServletRequest) request).getHeaders("X-Forwarded-For"))))) {
                chain.doFilter(request, response);
            }
            else {
                ((HttpServletResponse) response).setStatus(TOO_MANY_REQUESTS.value());
            }
        });
        filter.addUrlPatterns(PATH);
        return filter;
    }

    private Optional<String> address(List<String> forwarded)
    {
        return properties.behindProxy() ? Limits.forwarded(forwarded) : Optional.empty();
    }

    @Override
    public void setServletContext(ServletContext servletContext)
    {
        this.servletContext = servletContext;
    }

    @Override
    public void afterSingletonsInstantiated()
    {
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
                        address(request.getHeaders().getOrDefault("X-Forwarded-For", ImmutableList.of()))
                                .ifPresent(address -> config.getUserProperties().put(ServerSocket.ADDRESS, address));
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
