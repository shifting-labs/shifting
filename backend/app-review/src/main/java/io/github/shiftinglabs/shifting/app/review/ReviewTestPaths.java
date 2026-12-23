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
package io.github.shiftinglabs.shifting.app.review;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Tells a change's tests from its other code by the names of their paths alone, so a wrong guess costs the reviewer one sentence saying why
 * the question does not apply.
 */
final class ReviewTestPaths
{
    private static final Pattern TEST = Pattern.compile("(?:^|/)(?:src/(?:test|it)|tests?|testing|__tests__|e2e)/"
            + "|(?:^|/)(?:Test[A-Z0-9][^/]*|[^/]*(?:Tests?|IT))\\.(?:java|kt|scala|groovy|cs|swift)$"
            + "|[._-](?:test|spec)\\.[cm]?[jt]sx?$|(?:^|/)test_[^/]*\\.py$|_(?:test|spec)\\.(?:py|go|rb|rs|c|cc|cpp)$");
    private static final Pattern PROSE = Pattern.compile("(?:^|/)docs?/|\\.(?:md|mdx|rst|txt|adoc)$", Pattern.CASE_INSENSITIVE);

    private ReviewTestPaths() {}

    /** Whether paths include tests and other code, so that those tests can be asked to notice the change being undone. */
    static boolean touchesTestsAndCode(List<String> paths)
    {
        return paths.stream().anyMatch(ReviewTestPaths::test) && paths.stream().anyMatch(path -> !test(path) && !PROSE.matcher(path).find());
    }

    static boolean test(String path)
    {
        return TEST.matcher(path).find();
    }
}
