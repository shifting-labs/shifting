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
import jakarta.servlet.ServletContext;
import jakarta.websocket.DeploymentException;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.context.ServletContextAware;

import java.util.List;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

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
        try {
            container.addEndpoint(ServerEndpointConfig.Builder.create(ServerSocket.class, "/v1/connect")
                    .configurator(new ServerEndpointConfig.Configurator()
                    {
                        @Override
                        public <T> T getEndpointInstance(Class<T> type)
                        {
                            return type.cast(socket);
                        }

                        @Override
                        public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response)
                        {
                            // Behind Caddy, the address asking to join is the last one it forwarded.
                            List<String> forwarded = request.getHeaders().getOrDefault("X-Forwarded-For", ImmutableList.of());
                            if (properties.behindProxy() && !forwarded.isEmpty()) {
                                List<String> hops = ImmutableList.copyOf(forwarded.getLast().split(","));
                                config.getUserProperties().put(ServerSocket.ADDRESS, hops.getLast().strip());
                            }
                        }
                    })
                    .build());
        }
        catch (DeploymentException failed) {
            throw new IllegalStateException("The connect endpoint could not be added", failed);
        }
    }
}
