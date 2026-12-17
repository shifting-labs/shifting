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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A question asked in the browser's Ask: the pages it is about, the page in front first, and the text the user selected on that page.
 */
public record AssistantAsk(List<AssistantPage> pages, Optional<String> quote, Optional<JiraTicket> jira)
{
    public static final int MAXIMUM_PAGES = 5;
    public static final int MAXIMUM_QUOTE = 2_000;

    /** The ticket verified against the front page when the user sent the question. */
    public record JiraTicket(String connectionId, String cloudId, String issueId, String key)
    {
        public JiraTicket
        {
            checkText(connectionId, "connectionId");
            checkText(cloudId, "cloudId");
            checkText(issueId, "issueId");
            checkText(key, "key");
        }
    }

    public AssistantAsk
    {
        pages = ImmutableList.copyOf(pages);
        checkArgument(pages.size() <= MAXIMUM_PAGES, "a question is about at most %s pages", MAXIMUM_PAGES);
        checkOptionalText(quote, "quote", MAXIMUM_QUOTE);
        requireNonNull(jira, "jira is null");
        checkArgument(jira.isEmpty() || !pages.isEmpty() && pages.getFirst().read().read(), "A ticket needs an included page");
    }

    /** Whether a web page's own words came with it, which may try to steer whoever reads them. */
    public boolean web()
    {
        return !pages.isEmpty() || quote.isPresent();
    }

    public AssistantAsk withoutText()
    {
        return new AssistantAsk(pages.stream().map(AssistantPage::withoutText).collect(toImmutableList()), quote, jira);
    }
}
