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

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestReviewTestPaths
{
    @Test
    void aChangeTouchesTestsAndCodeWhenItsPathsNameBoth()
    {
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("plugin/catalog/src/main/java/com/example/Split.java",
                "plugin/catalog/src/test/java/com/example/TestSplit.java"))).isTrue();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("frontend/src/pulls/model.ts", "frontend/src/pulls/model.test.ts"))).isTrue();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("pkg/server.go", "pkg/server_test.go"))).isTrue();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("app/models.py", "tests/test_models.py"))).isTrue();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("pom.xml", "src/test/java/TestSplit.java"))).isTrue();

        // Tests alone, code alone, and tests beside prose only.
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("src/test/java/TestSplit.java", "src/test/resources/split.json"))).isFalse();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("src/main/java/Split.java", "pom.xml"))).isFalse();
        assertThat(ReviewTestPaths.touchesTestsAndCode(ImmutableList.of("src/test/java/TestSplit.java", "docs/src/main/sphinx/split.md", "README.md"))).isFalse();

        assertThat(ImmutableList.of("src/SplitTest.java", "src/SplitTests.kt", "src/SplitIT.java", "src/TestSplit.java", "web/split.spec.tsx", "lib/split_spec.rb", "e2e/split.ts"))
                .allMatch(ReviewTestPaths::test);
        // A name that only contains the word, or a production type named for a specification, is not a test.
        assertThat(ImmutableList.of("src/main/java/Attestation.java", "src/main/java/Audit.java", "src/main/java/PartitionSpec.java", "src/main/java/Testing.java",
                "src/latest/Split.java", "src/contest.ts"))
                .noneMatch(ReviewTestPaths::test);
    }
}
