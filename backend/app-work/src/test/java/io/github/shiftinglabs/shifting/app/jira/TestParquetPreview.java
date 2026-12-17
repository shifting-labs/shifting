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
package io.github.shiftinglabs.shifting.app.jira;

import dev.hardwood.InMemoryOutputFile;
import dev.hardwood.OutputFile;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.schema.FileSchema;
import dev.hardwood.writer.ParquetFileWriter;
import dev.hardwood.writer.RowWriter;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Base64;

import static dev.hardwood.metadata.RepetitionType.REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestParquetPreview
{
    // The same single row written by DuckDB, to exercise a writer independent of the preview reader.
    private static final String UNCOMPRESSED = """
            UEFSMRUAFRQVFCwVAhUAFQYVBgAAAgAAAAIBBQAAABUAFR4VHiwVAhUAFQYVBgAAAgAAAAIBBQAAAGhlbGxvFQIZPDUAGA1kdWNr
            ZGJfc2NoZW1hFQQAFQIlAhgDbnVtJSIAFQwlAhgHbWVzc2FnZSUAABYCGRwZLCYAHBUCGRUAGRgDbnVtFQAWAhY2FjYmCDwYBAUA
            AAAYBAUAAAAWACgEBQAAABgEBQAAABERAAAAJgAcFQwZFQAZGAdtZXNzYWdlFQAWAhZAFkAmPjwYBWhlbGxvGAVoZWxsbxYAKAVo
            ZWxsbxgFaGVsbG8REQAAABZ2FgImCBZ2ACgoRHVja0RCIHZlcnNpb24gdjEuNS42IChidWlsZCAwNjljYzlmOWI1KRksHAAAHAAA
            AO4AAABQQVIx
            """;
    private static final String SNAPPY = """
            UEFSMRUAFRQVGCwVAhUAFQYVBgAACiQCAAAAAgEFAAAAFQAVHhUiLBUCFQAVBhUGAAAPOAIAAAACAQUAAABoZWxsbxUCGTw1ABgN
            ZHVja2RiX3NjaGVtYRUEABUCJQIYA251bSUiABUMJQIYB21lc3NhZ2UlAAAWAhkcGSwmABwVAhkVABkYA251bRUCFgIWNhY6Jgg8
            GAQFAAAAGAQFAAAAFgAoBAUAAAAYBAUAAAAREQAAACYAHBUMGRUAGRgHbWVzc2FnZRUCFgIWQBZEJkI8GAVoZWxsbxgFaGVsbG8W
            ACgFaGVsbG8YBWhlbGxvEREAAAAWdhYCJggWfgAoKER1Y2tEQiB2ZXJzaW9uIHYxLjUuNiAoYnVpbGQgMDY5Y2M5ZjliNSkZLBwA
            ABwAAADuAAAAUEFSMQ==
            """;

    @Test
    void readsTheSchemaColumnStatisticsAndActualRows()
    {
        assertThat(ParquetPreview.read(Base64.getMimeDecoder().decode(UNCOMPRESSED)))
                .contains("rows=1", "columns=2", "num INT32", "message BYTE_ARRAY", "codec=UNCOMPRESSED", "nulls=0", "min=5 max=5", "num=5, message=hello");
        assertThat(ParquetPreview.read(Base64.getMimeDecoder().decode(SNAPPY))).contains("codec=SNAPPY", "num=5, message=hello");
    }

    @Test
    void invalidContentReportsTheFormatWithoutLeakingFileBytes()
    {
        assertThatThrownBy(() -> ParquetPreview.read(new byte[0])).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Parquet");
        byte[] broken = Base64.getMimeDecoder().decode(UNCOMPRESSED);
        broken[broken.length - 1] = 0;
        assertThatThrownBy(() -> ParquetPreview.read(broken)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Parquet").hasMessageNotContaining("hello");
    }

    @Test
    void wideSamplesFitWithinOneToolResult()
            throws IOException
    {
        assertThat(ParquetPreview.read(strings(16, "x".repeat(400))))
                .contains("rows=6", "codec=ZSTD", "Sample (first 5)").hasSizeLessThanOrEqualTo(24_000).endsWith("…");
    }

    @Test
    void oversizedSchemaStillProvidesMetadataWithoutDecodingRows()
            throws IOException
    {
        assertThat(ParquetPreview.read(strings(129, "x"))).contains("columns=129", "text128 BYTE_ARRAY", "Sample omitted").doesNotContain("text0=x");
    }

    private static byte[] strings(int columns, String value)
            throws IOException
    {
        FileSchema.Builder schema = FileSchema.builder("wide");
        for (int i = 0; i < columns; i++) {
            schema.primitive("text" + i, LogicalType.string(), REQUIRED);
        }
        InMemoryOutputFile file = OutputFile.inMemory();
        try (ParquetFileWriter writer = ParquetFileWriter.create(file, schema.build())) {
            RowWriter rows = writer.rowWriter();
            for (int i = 0; i < 6; i++) {
                rows.writeRow(row -> {
                    for (int column = 0; column < columns; column++) {
                        row.setString(column, value);
                    }
                });
            }
        }
        ByteBuffer buffer = file.buffer();
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
