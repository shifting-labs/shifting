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
package io.github.shiftinglabs.shifting.integration.google;

import java.nio.file.Path;

/** Gmail for one signed-in account: search, read, and the changes the user clicks. Nothing read here is stored. */
public interface GoogleMailbox
{
    /** One page of mail matching Gmail's own search syntax, newest first. */
    GoogleMailPage search(String profile, String query, String pageToken);

    /** Reads a message and marks it read, as opening it in Gmail does. */
    GoogleMessage open(String profile, String messageId);

    /** Saves an attachment into Shifting's private temporary folder and returns the file. */
    Path attachment(String profile, String messageId, String attachmentId);

    /** Sends a new message, a reply in its thread, or a forward that carries the original's attachments. */
    void send(String profile, GoogleOutgoingMail mail);

    void archive(String profile, String messageId);

    void star(String profile, String messageId, boolean starred);

    void markUnread(String profile, String messageId);
}
