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

import dev.hardwood.HardwoodContext;
import dev.hardwood.InputFile;
import dev.hardwood.metadata.ColumnChunk;
import dev.hardwood.metadata.ColumnMetaData;
import dev.hardwood.metadata.FileMetaData;
import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.RowGroup;
import dev.hardwood.metadata.Statistics;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.schema.ColumnSchema;
import dev.hardwood.schema.FileSchema;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.oneLine;
import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Bounded, in-memory evidence from a single attachment. No file paths or external references are followed. */
final class ParquetPreview
{
    private static final int MAXIMUM_TEXT = 24_000;
    private static final int MAXIMUM_DECODE_BYTES = 32 * 1024 * 1024;
    private static final int SAMPLE_ROWS = 5;

    private ParquetPreview() {}

    static String read(byte[] bytes)
    {
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN);
        checkArgument(bytes.length >= 12, "Invalid Parquet attachment");
        int footerSize = buffer.getInt(bytes.length - 8);
        checkArgument(footerSize > 0 && footerSize <= bytes.length - 12 && footerSize <= 1024 * 1024, "Invalid or oversized Parquet footer");
        try (HardwoodContext context = HardwoodContext.create(1);
                ParquetFileReader reader = ParquetFileReader.open(InputFile.of(buffer), context)) {
            FileMetaData file = reader.getFileMetaData();
            FileSchema schema = reader.getFileSchema();
            StringBuilder text = new StringBuilder("Parquet rows=%d, row groups=%d, columns=%d".formatted(file.numRows(), file.rowGroups().size(), schema.getColumnCount()));
            text.append("\nSchema and first row group statistics (physical bounds)");
            for (ColumnSchema column : schema.getColumns()) {
                text.append('\n').append(ellipsize(column.fieldPath().toString(), 200)).append(' ').append(column.type());
                Optional.ofNullable(column.logicalType()).ifPresent(type -> text.append(' ').append(type));
                if (!file.rowGroups().isEmpty()) {
                    appendStats(text, column, file.rowGroups().getFirst().columns().get(column.columnIndex()).metaData());
                }
                if (text.length() >= MAXIMUM_TEXT) {
                    break;
                }
            }
            if (file.numRows() > 0 && text.length() < MAXIMUM_TEXT) {
                if (schema.isFlatSchema() && schema.getColumnCount() <= 128 && canSample(file)) {
                    appendSample(text, reader);
                }
                else {
                    text.append("\nSample omitted for nested or oversized data.");
                }
            }
            return ellipsize(text.toString(), MAXIMUM_TEXT);
        }
        catch (IOException | RuntimeException failure) {
            throw new IllegalArgumentException("Could not read the Parquet attachment. The file is invalid or uses an unsupported encoding.", failure);
        }
    }

    // Even a few rows can require the entire dictionary and a full page per column.
    private static boolean canSample(FileMetaData file)
    {
        long bytesLeft = MAXIMUM_DECODE_BYTES;
        long valuesLeft = 2_000_000;
        for (RowGroup group : file.rowGroups()) {
            if (group.totalByteSize() < 0 || group.totalByteSize() > bytesLeft || group.numRows() < 0 || group.numRows() > valuesLeft) {
                return false;
            }
            for (ColumnChunk chunk : group.columns()) {
                ColumnMetaData data = chunk.metaData();
                if (!chunk.filePath().isEmpty() || data.totalUncompressedSize() < 0 || data.totalUncompressedSize() > bytesLeft
                        || data.numValues() < 0 || data.numValues() > valuesLeft) {
                    return false;
                }
                bytesLeft -= data.totalUncompressedSize();
                valuesLeft -= data.numValues();
            }
        }
        return true;
    }

    private static void appendStats(StringBuilder text, ColumnSchema column, ColumnMetaData metadata)
    {
        text.append(" codec=").append(metadata.codec());
        Statistics stats = metadata.statistics();
        if (stats == null) {
            text.append(" statistics unavailable");
            return;
        }
        Optional.ofNullable(stats.nullCount()).ifPresent(count -> text.append(" nulls=").append(count));
        Optional.ofNullable(stats.distinctCount()).ifPresent(count -> text.append(" distinct=").append(count));
        Optional.ofNullable(stats.minValue()).ifPresent(value -> text.append(stats.isMinValueExact() ? " min=" : " lowerBound=").append(bound(column, value)));
        Optional.ofNullable(stats.maxValue()).ifPresent(value -> text.append(stats.isMaxValueExact() ? " max=" : " upperBound=").append(bound(column, value)));
    }

    private static String bound(ColumnSchema column, byte[] bytes)
    {
        ByteBuffer value = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN);
        return switch (column.type()) {
            case INT32 -> Integer.toString(value.getInt());
            case INT64 -> Long.toString(value.getLong());
            case FLOAT -> Float.toString(value.getFloat());
            case DOUBLE -> Double.toString(value.getDouble());
            case BOOLEAN -> Boolean.toString(value.get() != 0);
            case BYTE_ARRAY, FIXED_LEN_BYTE_ARRAY, INT96 -> column.logicalType() instanceof LogicalType.StringType
                    ? oneLine(ellipsize(new String(bytes, UTF_8), 128)) : binary(bytes);
        };
    }

    private static String binary(byte[] bytes)
    {
        return "0x" + HexFormat.of().formatHex(bytes, 0, Math.min(bytes.length, 32)) + (bytes.length > 32 ? "…" : "");
    }

    private static void appendSample(StringBuilder text, ParquetFileReader reader)
            throws IOException
    {
        try (RowReader rows = reader.buildRowReader().head(SAMPLE_ROWS).build()) {
            text.append("\nSample (first ").append(Math.min(reader.getFileMetaData().numRows(), SAMPLE_ROWS)).append(")");
            while (text.length() < MAXIMUM_TEXT && rows.hasNext()) {
                rows.next();
                for (int index = 0; index < rows.getFieldCount() && text.length() < MAXIMUM_TEXT; index++) {
                    Object value = rows.getValue(index);
                    text.append(index == 0 ? "\n" : ", ").append(ellipsize(rows.getFieldName(index), 200)).append('=')
                            .append(value instanceof byte[] bytes ? binary(bytes) : oneLine(ellipsize(String.valueOf(value), 400)));
                }
            }
        }
    }
}
