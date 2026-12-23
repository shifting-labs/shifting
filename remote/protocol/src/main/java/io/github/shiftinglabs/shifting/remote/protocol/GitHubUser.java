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
package io.github.shiftinglabs.shifting.remote.protocol;

import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Who a person is on GitHub: the ID GitHub gave their account, which a rename keeps, and their username when it was looked up. An admin
 * named them, or GitHub said so when they signed in with it.
 */
public record GitHubUser(long id, String login)
{
    /** GitHub's usernames: letters, digits and hyphens, at most 39, not starting with a hyphen. */
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}");

    public GitHubUser
    {
        checkArgument(id > 0, "Invalid GitHub user ID");
        checkArgument(isLogin(login), "Invalid GitHub username");
    }

    public static boolean isLogin(String login)
    {
        return login != null && LOGIN.matcher(login).matches();
    }
}
