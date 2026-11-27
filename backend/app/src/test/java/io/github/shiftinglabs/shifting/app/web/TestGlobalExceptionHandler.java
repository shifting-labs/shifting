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

import io.github.shiftinglabs.shifting.app.companion.CompanionReadUnavailable;
import io.github.shiftinglabs.shifting.app.review.LocalRunRefusedException;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestGlobalExceptionHandler
{
    @Test
    void preservesNotFoundStatusForMissingResources()
            throws Exception
    {
        standaloneSetup(new MissingResourceController()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/ci-autofix/runs/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.path").value("/ci-autofix/runs/missing"));
    }

    @Test
    void reportsLocalRunRefusalReason()
            throws Exception
    {
        standaloneSetup(new MissingResourceController()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/agent/ide/refused"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("Your login shell environment could not be read"));
    }

    @Test
    void reportsARequestRecordsOwnReasonForABadBody()
            throws Exception
    {
        standaloneSetup(new MissingResourceController()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(post("/checked").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("text is blank"));
    }

    @ParameterizedTest
    @CsvSource({"AUTHENTICATION_REQUIRED,401", "FORBIDDEN,403", "MISSING_OR_INACCESSIBLE,404", "RATE_LIMITED,429",
            "REVISION_CONFLICT,409", "UNAVAILABLE,503", "INVALID_RESPONSE,502"})
    void preservesHostingFailuresForDesktopRoutes(HostingFailure.Kind kind, int statusCode)
            throws Exception
    {
        standaloneSetup(new MissingResourceController()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/prs/detail").param("kind", kind.name()))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.message").value("Refresh failed"))
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @ParameterizedTest
    @CsvSource({"404", "409"})
    void classifiesOnlyLocalCompanionReadGuardsWithoutExposingTheirDetails(int statusCode)
            throws Exception
    {
        standaloneSetup(new MissingResourceController()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/agent/companion/fixture-read").param("status", Integer.toString(statusCode)))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value("COMPANION_READ_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("This view is unavailable in its current Mac and repository scope."));
    }

    @RestController
    static class MissingResourceController
    {
        @GetMapping("/agent/companion/fixture-read")
        void companion(@RequestParam int status)
        {
            throw new CompanionReadUnavailable(HttpStatus.valueOf(status), "Private local context");
        }

        @GetMapping("/prs/detail")
        void hosting(@RequestParam HostingFailure.Kind kind)
        {
            throw new HostingFailure(kind, "Refresh failed");
        }

        @GetMapping("/ci-autofix/runs/missing")
        void missing()
                throws NoResourceFoundException
        {
            throw new NoResourceFoundException(HttpMethod.GET, "ci-autofix/runs/missing");
        }

        @PostMapping("/checked")
        void checked(@RequestBody CheckedRequest request) {}

        @GetMapping("/agent/ide/refused")
        void refused()
        {
            throw new LocalRunRefusedException("Your login shell environment could not be read");
        }
    }

    record CheckedRequest(String text)
    {
        CheckedRequest
        {
            checkText(text, "text");
        }
    }
}
