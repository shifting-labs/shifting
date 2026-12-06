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

import jakarta.servlet.ServletContext;
import jakarta.websocket.DeploymentException;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.context.ServletContextAware;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/**
 * Devices connect at {@code /v1/connect}, a standard Jakarta WebSocket endpoint on the embedded Tomcat, added once the server is up.
 * The commands run without it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
@EnableScheduling
public class SocketConfiguration
        implements ServletContextAware, SmartInitializingSingleton
{
    private final ServerSocket socket;
    private ServletContext servletContext;

    public SocketConfiguration(ServerSocket socket)
    {
        this.socket = requireNonNull(socket, "socket is null");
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
                    })
                    .build());
        }
        catch (DeploymentException failed) {
            throw new IllegalStateException("The connect endpoint could not be added", failed);
        }
    }
}
