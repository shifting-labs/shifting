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

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;

import java.util.List;

/** Every JSON column's mapper, so stored values cannot depend on which thread first loaded a codec. */
public final class JsonColumns
{
    private JsonColumns() {}

    /**
     * One mapper for a JSON column, configurable further by its caller.
     *
     * <p>The modules are named rather than discovered: {@code findAndRegisterModules} resolves
     * them through the context class loader of whichever thread first loads the calling class,
     * and in the packaged jar a background thread can carry a loader that sees neither datatype.
     * A mapper built there rejects every {@code Optional} and {@code Instant} it is asked to write.
     */
    public static ObjectMapper mapper()
    {
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new Jdk8Module())
                .registerModule(new JavaTimeModule())
                .registerModule(new SimpleModule()
                        .addDeserializer(AssistantReport.class, new AssistantReportDeserializer())
                        .addDeserializer(AssistantAssessment.class, new AssistantAssessmentDeserializer()));
        // A list saved as null, or missing from a row saved before the list existed, reads as empty. Lists only: a record has no
        // empty value, so one default for every type would fail on each record field saved as null.
        mapper.configOverride(List.class).setSetterInfo(JsonSetter.Value.forValueNulls(Nulls.AS_EMPTY));
        return mapper;
    }
}
