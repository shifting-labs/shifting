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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlError;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubApiSupport
{
    @Test
    void decodesIssueTypeNamesFromNullableTextOrObjectResponses()
            throws IOException
    {
        ObjectMapper mapper = new ObjectMapper();

        assertThat(GitHubApiSupport.issueTypeName(null)).isEmpty();
        assertThat(GitHubApiSupport.issueTypeName(mapper.readTree("null"))).isEmpty();
        assertThat(GitHubApiSupport.issueTypeName(mapper.readTree("\"Task\""))).contains("Task");
        assertThat(GitHubApiSupport.issueTypeName(mapper.readTree("{\"name\":\"Bug\"}"))).contains("Bug");
        assertThat(GitHubApiSupport.issueTypeName(mapper.readTree("{}"))).isEmpty();
        assertThat(GitHubApiSupport.issueTypeName(mapper.readTree("{\"name\":42}"))).isEmpty();
    }

    @Test
    void decodesGraphQlAnswersWithPartialMissingOrNoData()
    {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.test/graphql");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        RestClient client = builder.build();
        server.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess("""
                {"data":{"r0":null,"r1":{"pullRequest":{}}},"errors":[
                  {"type":"NOT_FOUND","message":"Could not resolve","path":["r0","pullRequest"],"locations":[{"line":1,"column":2}]},
                  {"message":"Index failed","path":[3]}]}
                """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess("""
                {"data":null,"errors":[{"message":"Something went wrong"}]}
                """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess("{\"data\":{\"viewer\":{\"login\":\"alice\",\"id\":7}}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess());
        for (String unreadable : ImmutableList.of("[]", "{\"errors\":{}}", "{\"errors\":null,\"data\":{}}", "{\"errors\":[\"boom\"],\"data\":{}}", "{\"data\":12}")) {
            server.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess(unreadable, MediaType.APPLICATION_JSON));
        }

        GraphQlResponse<ObjectNode> partial = graphqlData(graphql(client, "pat", "query", ImmutableMap.of()), ObjectNode.class);
        assertThat(partial.data().orElseThrow().path("r0").isNull()).isTrue();
        assertThat(partial.errors()).extracting(GraphQlError::field).containsExactly(Optional.of("r0"), Optional.empty());
        assertThat(partial.errors()).extracting(GraphQlError::type).containsExactly(Optional.of("NOT_FOUND"), Optional.empty());

        GraphQlResponse<ObjectNode> failed = graphqlData(graphql(client, "pat", "query", ImmutableMap.of()), ObjectNode.class);
        assertThat(failed.data()).isEmpty();
        assertThat(failed.errors()).singleElement().satisfies(error -> assertThat(error.message()).contains("Something went wrong"));

        GraphQlResponse<ViewerData> typed = graphqlData(graphql(client, "pat", "query", ImmutableMap.of()), ViewerData.class);
        assertThat(typed.data()).contains(new ViewerData(new Viewer(Optional.of("alice"))));
        assertThat(typed.errors()).isEmpty();

        GraphQlResponse<ObjectNode> empty = graphqlData(graphql(client, "pat", "query", ImmutableMap.of()), ObjectNode.class);
        assertThat(empty.data()).isEmpty();
        assertThat(empty.errors()).isEmpty();

        for (int index = 0; index < 5; index++) {
            GraphQlResponse<ObjectNode> unreadable = graphqlData(graphql(client, "pat", "query", ImmutableMap.of()), ObjectNode.class);
            assertThat(unreadable.data()).isEmpty();
            assertThat(unreadable.errors()).containsExactly(new GraphQlError(Optional.empty(), Optional.empty(), ImmutableList.of()));
        }
        server.verify();
    }

    @Test
    void summarizesAnHtmlErrorPageInsteadOfDumpingIt()
    {
        String unicorn = "<!DOCTYPE html>\n<html><head><title>Unicorn!</title></head>" + "<body>" + "x".repeat(5000) + "</body></html>";

        String summary = GitHubApiSupport.summarizeErrorBody(unicorn);

        assertThat(summary).startsWith("(HTML error page,");
        assertThat(summary).contains(String.valueOf(unicorn.length()));
        assertThat(summary).doesNotContain("Unicorn");
    }

    @Test
    void keepsSmallJsonErrorsVerbatim()
    {
        String json = "{\"message\":\"Not Found\",\"documentation_url\":\"https://docs.github.com\"}";

        assertThat(GitHubApiSupport.summarizeErrorBody(json)).isEqualTo(json);
    }

    @Test
    void reportsEmptyBodies()
    {
        assertThat(GitHubApiSupport.summarizeErrorBody(null)).isEqualTo("(empty body)");
        assertThat(GitHubApiSupport.summarizeErrorBody("   ")).isEqualTo("(empty body)");
    }

    @Test
    void truncatesAnOversizedNonHtmlBody()
    {
        String big = "y".repeat(4000);

        String summary = GitHubApiSupport.summarizeErrorBody(big);

        assertThat(summary).hasSizeLessThan(big.length());
        assertThat(summary).endsWith("(truncated, 4000 bytes)");
    }

    @Test
    void explainsHowToFixAPersonalAccessTokenPermissionFailure()
    {
        HttpClientErrorException upstream = HttpClientErrorException.create(
                HttpStatus.FORBIDDEN,
                "Forbidden",
                null,
                "{\"message\":\"Resource not accessible by personal access token\"}".getBytes(UTF_8),
                null);

        assertThat(GitHubApiSupport.toReadableException(upstream).getReason())
                .contains("Grant it access to this repository")
                .contains("Settings → Credentials");
    }

    private record ViewerData(Viewer viewer) {}

    private record Viewer(Optional<String> login) {}
}
