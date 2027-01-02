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

import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The private build caches of one reviewed head: a Maven repository, a Gradle home and an npm cache. A review's commands write there, not in the
 * user's shared caches, and read third-party artifacts from the shared caches behind them, so a pull request's build output never reaches a cache a
 * later build of the user trusts, and one head's output is never read for another head.
 */
final class ReviewBuildCaches
{
    // Both values become directory names.
    private static final Pattern NAME = Pattern.compile("[0-9A-Za-z_-]{1,64}");
    private static final int HEAD_LENGTH = 12;

    private ReviewBuildCaches() {}

    /** A review's Maven repository for a head; the agent passes it as {@code -Dmaven.repo.local}. */
    static Path mavenRepository(String reviewId, String headSha)
    {
        return head(reviewId, headSha).resolve("m2");
    }

    /** A review's Gradle home for a head; the agent passes it as {@code GRADLE_USER_HOME}. */
    static Path gradleHome(String reviewId, String headSha)
    {
        return head(reviewId, headSha).resolve("gradle");
    }

    /** A review's npm cache for a head; the agent passes it as {@code npm_config_cache}. */
    static Path npmCache(String reviewId, String headSha)
    {
        return head(reviewId, headSha).resolve("npm");
    }

    /** Maven's default shared repository. A localRepository chosen in settings.xml is not read, so its artifacts are downloaded again. */
    static Path sharedMavenRepository()
    {
        return Path.of(System.getProperty("user.home"), ".m2", "repository");
    }

    /** The user's shared Gradle home: libraries in {@code caches}, which Gradle can read there without writing, and Gradle itself in {@code wrapper/dists}. */
    static Path sharedGradleHome()
    {
        return Path.of(System.getProperty("user.home"), ".gradle");
    }

    /** Removes every head's caches of a review; a link inside is removed, never followed. */
    static void delete(String reviewId)
            throws IOException
    {
        Path root = root(reviewId);
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            // macOS has no secure directory stream, so the insecure walk is the only option here.
            MoreFiles.deleteRecursively(root, RecursiveDeleteOption.ALLOW_INSECURE);
        }
    }

    private static Path head(String reviewId, String headSha)
    {
        checkArgument(NAME.matcher(headSha).matches(), "headSha is not a plain revision");
        return root(reviewId).resolve(headSha.substring(0, Math.min(HEAD_LENGTH, headSha.length())));
    }

    // ponytail: java.io.tmpdir is private to the user on macOS, and both providers' sandboxes may write it without a new
    // grant. Use a per-user directory instead if Shifting ever runs where the temporary directory is a shared /tmp.
    private static Path root(String reviewId)
    {
        checkArgument(NAME.matcher(reviewId).matches(), "reviewId is not a plain identifier");
        Path temporary = Path.of(System.getProperty("java.io.tmpdir"));
        try {
            // The sandboxes grant the resolved directory, and on macOS /var is a link.
            temporary = temporary.toRealPath();
        }
        catch (IOException unresolved) {
            temporary = temporary.toAbsolutePath();
        }
        return temporary.resolve("shifting-review-builds").resolve(reviewId);
    }
}
