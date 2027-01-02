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
package io.github.shiftinglabs.shifting.app.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Keeps a task host's saved sign-ins on the host. Another computer of the account may ask for anything the app's own window does, and its call names
 * it, but never for a saved token, nor in the name of the host's phone helper: whoever pairs a phone can have that phone given the sign-ins.
 * The routes match as the handlers' own do, so no other spelling of a path or method gets by.
 */
@Component
public class OtherComputerCalls
        implements HandlerInterceptor, WebMvcConfigurer
{
    /** Set by the host part of the remote plugin alone, which drops a caller's own. */
    private static final String COMPUTER_HEADER = "X-Shifting-Computer";

    @Override
    public void addInterceptors(InterceptorRegistry registry)
    {
        registry.addInterceptor(this).addPathPatterns("/api/auth/github/token/value", "/agent/companion/**")
                // What a computer says there about itself.
                .excludePathPatterns("/agent/companion/computers");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
    {
        if (request.getHeader(COMPUTER_HEADER) != null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your server never gives its sign-ins to another computer");
        }
        return true;
    }
}
