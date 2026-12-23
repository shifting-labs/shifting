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
package io.github.shiftinglabs.shifting.app.jira;

import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;

/** A link selects a saved account and site. Never send credentials to a host supplied by a page or an agent. */
public record JiraTicketReference(String connectionId, String cloudId, String key)
{
    private static final Pattern TICKET = Pattern.compile("(?i)(?:(https://[a-z0-9.-]+)/browse/)?([a-z][a-z0-9_]*-[1-9][0-9]*)");

    private record SiteAccount(String connectionId, JiraDtos.Site site) {}

    private static List<SiteAccount> sites(JiraConnections connections)
    {
        return connections.list().stream().filter(connection -> connection.state().equals("connected") && connection.duplicateOf().isEmpty())
                .flatMap(connection -> connection.sites().stream().map(site -> new SiteAccount(connection.id(), site)))
                .collect(toImmutableList());
    }

    public static boolean available(JiraConnections connections)
    {
        return !sites(connections).isEmpty();
    }

    /** With one connected account and site, a key alone names one ticket. */
    public static boolean keyIsEnough(JiraConnections connections)
    {
        return sites(connections).size() == 1;
    }

    public static JiraTicketReference resolve(JiraConnections connections, String ticket)
    {
        String reference = ticket.strip();
        Matcher match = TICKET.matcher(reference.startsWith("https://") ? reference.replaceFirst("/?(?:[?#].*)?$", "") : reference);
        checkArgument(match.matches(), "Give a Jira key or its HTTPS /browse/ link");
        Optional<String> origin = Optional.ofNullable(match.group(1));
        List<SiteAccount> matches = sites(connections).stream().filter(account -> origin.map(account.site().url()::equalsIgnoreCase).orElse(true)).collect(toImmutableList());
        checkState(!matches.isEmpty(), "No connected Jira site matches that ticket");
        checkState(matches.stream().map(account -> account.site().id()).distinct().count() == 1, "Several Jira sites are connected. Give the ticket's full /browse/ link.");
        checkState(matches.size() == 1, "Several accounts are connected to this Jira site. Use the ticket's linked task or Jira.");
        SiteAccount account = matches.getFirst();
        return new JiraTicketReference(account.connectionId(), account.site().id(), match.group(2).toUpperCase(Locale.ROOT));
    }

    public JiraIssue refresh(JiraClient client)
    {
        JiraIssue issue = client.refreshIssueByKey(connectionId, cloudId, key);
        checkState(connectionId.equals(issue.connectionId()) && cloudId.equals(issue.cloudId()) && key.equals(issue.key()),
                "Jira returned another ticket. Check the current ticket link.");
        return issue;
    }
}
