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
package io.github.shiftinglabs.shifting.remote.server.chat;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.File;
import io.github.shiftinglabs.shifting.remote.server.RemoteServerProperties;
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFiles.Refused;
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFiles.Refused.Why;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatFileEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReportEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReportEntity.Line;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFileRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReportFileRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReportRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestFullDisk
{
    private final AtomicLong free = new AtomicLong(ChatFiles.LEFT_FREE + 100);
    private final ChatFileRepository kept = mock(ChatFileRepository.class);
    private final ChatReportFileRepository copies = mock(ChatReportFileRepository.class);

    private ChatFiles files(Path folder)
    {
        Duration second = Duration.ofSeconds(1);
        return new ChatFiles(kept, copies, mock(ChatReportRepository.class), mock(AccountRepository.class),
                new RemoteServerProperties("test.example", "", "admin@example.com", false, second, second, second, second, "", "", "", RemoteServerProperties.Signup.INVITE,
                        "https://example.com/", "", "", 500, 3000, 120, folder.toString(), 300, 0, "", "", "", ""), Clock.systemUTC())
        {
            @Override
            long free()
            {
                return free.get();
            }
        };
    }

    @Test
    void aReportKeepsNamesAloneOnceTheDiskIsFull(@TempDir Path folder)
    {
        ChatMessageEntity message = new ChatMessageEntity(UUID.randomUUID(), "talk", 1, 1, "sam", "", Optional.empty(), 0, false);
        ChatFileEntity picture = new ChatFileEntity(UUID.randomUUID(), "sam", 9, 0);
        picture.attach(message, 0, new File(UUID.randomUUID(), "rude.png", 9, Optional.of(new File.Picture(640, 480)), Optional.empty()), true);
        when(kept.findByMessageIdInOrderByPlace(any())).thenReturn(ImmutableList.of(picture));
        when(copies.save(any())).then(returnsFirstArg());
        free.set(ChatFiles.LEFT_FREE - 1);
        files(folder).copy(new ChatReportEntity("sam", Optional.of(message.getId()), Optional.empty(), ImmutableList.of(new Line("sam", "", 0, message.getId())), 0),
                ImmutableList.of());
        verify(copies).save(argThat(copy -> copy.getName().equals("rude.png") && copy.getWidth() == null));
        assertThat(folder).isEmptyDirectory();
    }

    @Test
    void filesStopBeforeTheDiskIsFullAndGoOnOnceItHasRoom(@TempDir Path folder)
    {
        ChatFiles files = files(folder);
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> files.start("jane", id, 101)).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.why()).isEqualTo(Why.DISK_FULL));
        assertThat(folder).isEmptyDirectory();
        files.start("jane", id, 100);
        assertThat(files.append(id, 100, 0, new byte[60])).isEqualTo(60);
        free.set(ChatFiles.LEFT_FREE - 1);
        assertThatThrownBy(() -> files.append(id, 100, 60, new byte[40])).isInstanceOfSatisfying(Refused.class, refused -> assertThat(refused.why()).isEqualTo(Why.DISK_FULL));
        free.set(ChatFiles.LEFT_FREE);
        assertThat(files.append(id, 100, 60, new byte[40])).isEqualTo(100);
    }
}
