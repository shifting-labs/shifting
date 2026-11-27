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
package io.github.shiftinglabs.shifting.persistence.sqlite.converter;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Month;
import java.time.Year;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
/**
 * Stores {@link Instant} values as ISO-8601 text in SQLite.
 *
 * <p>Hibernate's native Instant mapping calls setTimestamp() on SQLite-JDBC. That driver stores the value as raw epoch milliseconds
 * (a long integer), then getTimestamp() fails to parse it back as a date string.
 * This converter bypasses that path by going through getString()/setString() instead.
 * Fields with {@code disableConversion = true} retain their existing native timestamp columns.
 */
@Converter(autoApply = true)
public class InstantToTextConverter
        implements AttributeConverter<Instant, String>
{
    private static final DateTimeFormatter FORMAT = new DateTimeFormatterBuilder().appendInstant(9).toFormatter();

    @Override
    public String convertToDatabaseColumn(Instant attribute)
    {
        return attribute == null ? null : format(attribute);
    }

    /** SQLite orders these columns as text, so fractional seconds must have the same width. */
    public static String format(Instant value)
    {
        return FORMAT.format(value);
    }

    @Override
    public Instant convertToEntityAttribute(String dbData)
    {
        return dbData == null ? null : parse(dbData);
    }

    /**
     * Reads the fixed-width text {@link #format} writes without {@link Instant#parse}, whose formatter allocates about a kilobyte a value
     * and a pull request list reads tens of thousands. Any other text goes through {@link Instant#parse}, which also reports bad text.
     */
    private static Instant parse(String text)
    {
        if (text.length() != 30 || text.charAt(4) != '-' || text.charAt(7) != '-' || text.charAt(10) != 'T' || text.charAt(13) != ':'
                || text.charAt(16) != ':' || text.charAt(19) != '.' || text.charAt(29) != 'Z') {
            return Instant.parse(text);
        }
        int year = digits(text, 0, 4);
        int month = digits(text, 5, 7);
        int day = digits(text, 8, 10);
        int hour = digits(text, 11, 13);
        int minute = digits(text, 14, 16);
        int second = digits(text, 17, 19);
        int nanos = digits(text, 20, 29);
        if ((year | day | hour | minute | second | nanos) < 0 || month < 1 || month > 12 || day < 1 || day > Month.of(month).length(Year.isLeap(year))
                || hour > 23 || minute > 59 || second > 59) {
            return Instant.parse(text);
        }
        return Instant.ofEpochSecond(LocalDate.of(year, month, day).toEpochDay() * 86_400 + hour * 3_600 + minute * 60 + second, nanos);
    }

    /** The number the digits in {@code [from, to)} spell, or -1 when one is not a digit. */
    private static int digits(String text, int from, int to)
    {
        int value = 0;
        for (int index = from; index < to; index++) {
            int digit = text.charAt(index) - '0';
            if (digit < 0 || digit > 9) {
                return -1;
            }
            value = value * 10 + digit;
        }
        return value;
    }
}
