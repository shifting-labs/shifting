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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestReviewBuildCaches
{
    @Test
    void eachReviewedHeadHasItsOwnCachesInFrontOfTheSharedOnes()
            throws IOException
    {
        Path head = Path.of(System.getProperty("java.io.tmpdir")).toRealPath().resolve("shifting-review-builds/3f0c1a52-review/111111111111");
        assertThat(ReviewBuildCaches.mavenRepository("3f0c1a52-review", "1111111111111111111111111111111111111111")).isEqualTo(head.resolve("m2"));
        assertThat(ReviewBuildCaches.gradleHome("3f0c1a52-review", "1111111111111111111111111111111111111111")).isEqualTo(head.resolve("gradle"));
        assertThat(ReviewBuildCaches.npmCache("3f0c1a52-review", "1111111111111111111111111111111111111111")).isEqualTo(head.resolve("npm"));
        // A different head builds in a different place, so one head's output is never read for another.
        assertThat(ReviewBuildCaches.mavenRepository("3f0c1a52-review", "2222222222222222222222222222222222222222")).isNotEqualTo(head.resolve("m2"));
        assertThat(ReviewBuildCaches.sharedMavenRepository()).isEqualTo(Path.of(System.getProperty("user.home"), ".m2", "repository"));
        assertThat(ReviewBuildCaches.sharedGradleHome()).isEqualTo(Path.of(System.getProperty("user.home"), ".gradle"));

        assertThatThrownBy(() -> ReviewBuildCaches.mavenRepository("../escape", "1111")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReviewBuildCaches.gradleHome("review", "1111/../..")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReviewBuildCaches.delete("review/..")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deletingRemovesEveryHeadOfTheReviewAndNeverFollowsALink(@TempDir Path outside)
            throws IOException
    {
        String reviewId = "test-" + UUID.randomUUID();
        Path kept = Files.writeString(outside.resolve("kept.jar"), "kept");
        Path first = ReviewBuildCaches.mavenRepository(reviewId, "1111111111111111");
        Files.writeString(Files.createDirectories(first.resolve("org/example/widget")).resolve("widget.jar"), "installed");
        Path second = Files.createDirectories(ReviewBuildCaches.gradleHome(reviewId, "2222222222222222"));
        Files.createSymbolicLink(second.resolve("linked"), outside);
        String other = "test-" + UUID.randomUUID();
        Path untouched = Files.createDirectories(ReviewBuildCaches.npmCache(other, "1111111111111111"));

        ReviewBuildCaches.delete(reviewId);

        assertThat(first.getParent().getParent()).doesNotExist();
        assertThat(kept).hasContent("kept");
        assertThat(untouched).isDirectory();
        ReviewBuildCaches.delete(other);
        // A review that never built anything has nothing to remove.
        ReviewBuildCaches.delete(other);
        assertThat(untouched.getParent().getParent()).doesNotExist();
    }
}
