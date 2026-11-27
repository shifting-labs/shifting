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

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSortedSet;
import com.google.common.collect.ListMultimap;
import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;
import com.google.common.io.MoreFiles;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Safe working-copy file access, path decoding, and stable status fingerprints shared by code readers. */
final class WorkingCopyFiles
{
    static final int MAXIMUM_FILE_BYTES = 2 * 1024 * 1024;

    private WorkingCopyFiles() {}

    /** SHA-256 over HEAD and each uncommitted or working-copy-only path with the hash of its bytes, in path order. */
    static String fingerprint(Path checkout, String head, Set<String> paths)
    {
        Hasher hasher = Hashing.sha256().newHasher().putString(head, UTF_8).putByte((byte) 0);
        for (String path : ImmutableSortedSet.copyOf(paths)) {
            hasher.putString(path, UTF_8).putByte((byte) 0).putString(contentHash(checkout.resolve(path)), UTF_8).putByte((byte) 0);
        }
        return hasher.hash().toString();
    }

    static String contentHash(Path file)
    {
        try {
            if (Files.isSymbolicLink(file)) {
                return "link:" + Files.readSymbolicLink(file);
            }
            // A deleted path, or a directory such as an unregistered nested repository.
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                return "-";
            }
            return MoreFiles.asByteSource(file).hash(Hashing.sha256()).toString();
        }
        catch (IOException failure) {
            return "unreadable";
        }
    }

    /** Git's C-quoted name, with {@code core.quotePath=false} so only quotes, backslashes and control characters are escaped. */
    static String unquote(String quoted)
    {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int end = quoted.length() - 1;
        for (int index = 1; index < end; ) {
            int codePoint = quoted.codePointAt(index);
            index += Character.charCount(codePoint);
            if (codePoint != '\\' || index >= end) {
                bytes.writeBytes(Character.toString(codePoint).getBytes(UTF_8));
                continue;
            }
            char escaped = quoted.charAt(index++);
            switch (escaped) {
                case 'a' -> bytes.write(7);
                case 'b' -> bytes.write('\b');
                case 't' -> bytes.write('\t');
                case 'n' -> bytes.write('\n');
                case 'v' -> bytes.write(11);
                case 'f' -> bytes.write('\f');
                case 'r' -> bytes.write('\r');
                default -> {
                    if (escaped >= '0' && escaped <= '3' && index + 1 < end) {
                        bytes.write(Integer.parseInt(quoted.substring(index - 1, index + 2), 8));
                        index += 2;
                    }
                    else {
                        bytes.write(escaped);
                    }
                }
            }
        }
        return bytes.toString(UTF_8);
    }

    /** Reads up to one byte past the size cap, refusing a path whose real location leaves the working copy. */
    static byte[] readCheckout(Path root, String path)
    {
        try {
            Path real = root.resolve(path).toRealPath();
            checkArgument(real.startsWith(root), "path leaves the working copy: %s", path);
            if (!Files.isRegularFile(real)) {
                throw notFound(path);
            }
            try (InputStream input = Files.newInputStream(real)) {
                return input.readNBytes(MAXIMUM_FILE_BYTES + 1);
            }
        }
        catch (IOException failure) {
            throw notFound(path);
        }
    }

    /** Whether the file or any directory between it and the checkout root is a symbolic link, so a PR cannot aim an editable path elsewhere. */
    static boolean symlinked(Path root, String path)
    {
        Path current = root;
        for (String name : Splitter.on('/').split(path)) {
            current = current.resolve(name);
            if (Files.isSymbolicLink(current)) {
                return true;
            }
        }
        return false;
    }

    static void checkPath(String path)
    {
        checkArgument(path != null && !path.isBlank(), "path must not be blank");
        checkArgument(path.indexOf('\0') < 0 && path.indexOf('\\') < 0, "path must not contain NUL or backslash characters");
        checkArgument(!path.startsWith("/"), "path must be repository-relative");
        for (String name : Splitter.on('/').split(path)) {
            checkArgument(!name.isEmpty() && !name.equals(".") && !name.equals(".."), "path must be a normalized repository-relative path");
            // Git never tracks a .git component; a worktree's .git file would only reveal where its metadata lives.
            checkArgument(!name.equalsIgnoreCase(".git"), "path must not name Git metadata");
        }
    }

    /** NUL-terminated Git output entries; truncated output loses its last, possibly partial, entry. */
    static List<String> entries(String output, boolean truncated)
    {
        String complete = truncated ? output.substring(0, output.lastIndexOf('\0') + 1) : output;
        return Splitter.on('\0').omitEmptyStrings().splitToList(complete);
    }

    /** Porcelain v1 status codes by path. A rename or copy entry is followed by its source path, which names no current file. */
    static ListMultimap<String, String> statusCodes(List<String> entries)
    {
        ImmutableListMultimap.Builder<String, String> codes = ImmutableListMultimap.builder();
        for (int index = 0; index < entries.size(); index++) {
            String entry = entries.get(index);
            checkState(entry.length() > 3 && entry.charAt(2) == ' ', "Unexpected Git status entry: %s", entry);
            String code = entry.substring(0, 2);
            codes.put(entry.substring(3), code);
            if (code.indexOf('R') >= 0 || code.indexOf('C') >= 0) {
                index++;
            }
        }
        return codes.build();
    }

    static ReviewNotFoundException notFound(String path)
    {
        return new ReviewNotFoundException("File not found: " + path);
    }
}
