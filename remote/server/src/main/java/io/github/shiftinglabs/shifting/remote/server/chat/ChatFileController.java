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

import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.server.FilePasses;
import io.github.shiftinglabs.shifting.remote.server.FilePasses.Pass;
import io.github.shiftinglabs.shifting.remote.server.Limits;
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFiles.Refused;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.github.shiftinglabs.shifting.remote.server.SocketConfiguration.IN_PART;
import static java.util.Objects.requireNonNull;

/**
 * Where devices send the files of their messages and get those of others, a piece at a time, each request with the device's
 * {@link FilePasses pass}. So no request is long: a drop costs one piece, and nobody's slow line holds much. A file is always something to
 * save, never a page to open, whatever is in it.
 */
@RestController
@RequestMapping("/v1/files/{id}")
public class ChatFileController
{
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private final FilePasses passes;
    private final ChatFiles files;
    private final Limits limits;
    private final TransactionOperations transactions;

    public ChatFileController(FilePasses passes, ChatFiles files, Limits limits, TransactionOperations transactions)
    {
        this.passes = requireNonNull(passes, "passes is null");
        this.files = requireNonNull(files, "files is null");
        this.limits = requireNonNull(limits, "limits is null");
        this.transactions = requireNonNull(transactions, "transactions is null");
    }

    /** What a request does for the person whose device shows its pass. */
    @FunctionalInterface
    private interface Step<T>
    {
        ResponseEntity<T> take(Pass pass)
                throws IOException;
    }

    /**
     * Takes the piece {@code at} which a file of this size goes on, and answers how much of it is here then: where the next one starts, also
     * when a slow line got only part of it here in time. An empty piece only asks that, and starts a file nobody has sent any of.
     */
    @PutMapping
    public ResponseEntity<Long> take(@RequestHeader(name = HttpHeaders.AUTHORIZATION, defaultValue = "") String pass, @PathVariable UUID id, @RequestParam long size,
            @RequestParam(defaultValue = "0") long at, HttpServletRequest request, InputStream body)
    {
        return receive(pass, current -> {
            if (size < 1 || size > ChatFrame.MAX_FILE || at < 0) {
                return ResponseEntity.badRequest().build();
            }
            String accountId = current.device().accountId();
            request.setAttribute(IN_PART, false);
            byte[] piece = body.readNBytes(ChatFiles.PIECE + 1);
            if (piece.length > ChatFiles.PIECE) {
                return ResponseEntity.badRequest().build();
            }
            if (!limits.maySendPiece(accountId, piece.length)) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
            }
            return withFile(pass, () -> {
                files.start(accountId, id, size);
                return ResponseEntity.ok(files.append(id, size, at, piece));
            });
        });
    }

    /** Takes the small picture beside a file that's started, whole. */
    @PutMapping("/small")
    public ResponseEntity<Void> takeSmall(@RequestHeader(name = HttpHeaders.AUTHORIZATION, defaultValue = "") String pass, @PathVariable UUID id, HttpServletRequest request,
            InputStream body)
    {
        return receive(pass, current -> {
            String accountId = current.device().accountId();
            request.setAttribute(IN_PART, false);
            byte[] picture = body.readNBytes(ChatFiles.MOST_SMALL + 1);
            if (request.getAttribute(IN_PART).equals(true)) {
                // Half of it is none, and its app sends it again after this.
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
            }
            if (picture.length == 0 || picture.length > ChatFiles.MOST_SMALL) {
                return ResponseEntity.badRequest().build();
            }
            if (!limits.maySendPiece(accountId, picture.length)) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
            }
            return withFile(pass, () -> {
                files.small(accountId, id, picture);
                return ResponseEntity.ok().build();
            });
        });
    }

    /** Uploads alone need an extra device check before waiting for the body, outside the transaction. */
    private <T> ResponseEntity<T> receive(String pass, Step<T> read)
    {
        return step(pass, current -> passes.holds(current) ? read.take(current) : ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    /** Check the device in the same transaction that owns the file and reads or writes its bytes. */
    private <T> ResponseEntity<T> withFile(String pass, Supplier<ResponseEntity<T>> transfer)
    {
        return transactions.execute(ignored -> passes.shown(pass).filter(passes::holds).isPresent() ? transfer.get() : ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    /** What's in a file from there on, as far as one piece goes. */
    @GetMapping
    public ResponseEntity<Void> give(@RequestHeader(name = HttpHeaders.AUTHORIZATION, defaultValue = "") String pass, @PathVariable UUID id,
            @RequestParam(defaultValue = "0") long at, HttpServletResponse response)
    {
        return give(pass, accountId -> files.find(accountId, id), at, ChatFiles.PIECE_OUT, response);
    }

    @GetMapping("/small")
    public ResponseEntity<Void> giveSmall(@RequestHeader(name = HttpHeaders.AUTHORIZATION, defaultValue = "") String pass, @PathVariable UUID id, HttpServletResponse response)
    {
        return give(pass, accountId -> files.findSmall(accountId, id), 0, ChatFiles.MOST_SMALL, response);
    }

    private ResponseEntity<Void> give(String pass, Function<String, Optional<Path>> find, long at, int most, HttpServletResponse response)
    {
        return step(pass, current -> {
            String accountId = current.device().accountId();
            // Read before releasing the database connection. Deletion and reuse of an ID can otherwise change what its path points to.
            ResponseEntity<byte[]> found = withFile(pass, () -> at < 0 ? ResponseEntity.notFound().build() :
                    ResponseEntity.of(find.apply(accountId).map(path -> ChatFiles.piece(path, at, most))));
            if (!found.hasBody()) {
                return ResponseEntity.status(found.getStatusCode()).build();
            }
            byte[] piece = requireNonNull(found.getBody(), "piece is null");
            if (!limits.mayGetPiece(accountId, piece.length)) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
            }
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setContentLength(piece.length);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("Content-Security-Policy", "default-src 'none'; sandbox");
            // Written here and not by Spring afterwards, so that it's on its way for as long as whoever asked takes to read it.
            response.getOutputStream().write(piece);
            response.flushBuffer();
            return null;
        });
    }

    /** Who asks is settled before anything they send is read, and whether they ask too much before the database is asked for anything. */
    private <T> ResponseEntity<T> step(String authorization, Step<T> step)
    {
        Optional<Pass> pass = passes.shown(authorization);
        if (pass.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String accountId = pass.get().device().accountId();
        if (!limits.mayStartPiece(accountId)) {
            // Soon it may, unlike once it's too much for a day.
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "1").build();
        }
        long before = THREADS.getCurrentThreadCpuTime();
        try {
            return step.take(pass.get());
        }
        catch (Refused refused) {
            return ResponseEntity.status(switch (refused.why()) {
                case NOT_YOURS -> HttpStatus.NOT_FOUND;
                case PERSON_FULL -> HttpStatus.PAYLOAD_TOO_LARGE;
                case DISK_FULL -> HttpStatus.INSUFFICIENT_STORAGE;
            }).build();
        }
        catch (IOException dropped) {
            // Nobody is left to hear it.
            return ResponseEntity.badRequest().build();
        }
        finally {
            limits.pieceDone(accountId, Duration.ofNanos(THREADS.getCurrentThreadCpuTime() - before));
        }
    }
}
