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
package com.bytequay.agent.sdk.impl;

import com.bytequay.agent.AgentException;
import com.bytequay.agent.cli.process.ProcessSupervisor;
import com.bytequay.agent.cli.process.impl.DefaultProcessSupervisor;
import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An agent's state folder: the records of the processes its sessions start and each session's working files. Agents that share a folder
 * in one program share its supervisor, so one owner keeps the folder's process records.
 */
final class StateFolder
{
    private static final Map<Path, StateFolder> OPEN = new ConcurrentHashMap<>();

    private final Path root;
    private final ProcessSupervisor supervisor;

    static StateFolder open(Path directory)
    {
        Path root = directory.toAbsolutePath().normalize();
        try {
            return OPEN.computeIfAbsent(root, StateFolder::new);
        }
        catch (UncheckedIOException failure) {
            throw new AgentException("The state folder could not be prepared: " + root, failure.getCause());
        }
    }

    private StateFolder(Path root)
    {
        this.root = root;
        try {
            Files.createDirectories(root);
            Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
            Path processes = Files.createDirectories(root.resolve("processes"));
            this.supervisor = new DefaultProcessSupervisor(Files.createDirectories(processes.resolve("markers")),
                    new FileLaunchIntents(Files.createDirectories(processes.resolve("intents"))));
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    Path root()
    {
        return root;
    }

    ProcessSupervisor supervisor()
    {
        return supervisor;
    }

    /** A new folder for one session's provider settings and temporary files. */
    Path sessionDirectory(String id)
    {
        try {
            return Files.createDirectories(root.resolve("sessions").resolve(id));
        }
        catch (IOException failure) {
            throw new AgentException("The session folder could not be prepared", failure);
        }
    }

    static void delete(Path sessionDirectory)
    {
        try {
            if (Files.exists(sessionDirectory)) {
                // macOS has no secure directory stream; the folder is this agent's own.
                MoreFiles.deleteRecursively(sessionDirectory, RecursiveDeleteOption.ALLOW_INSECURE);
            }
        }
        catch (IOException failure) {
            System.getLogger(StateFolder.class.getName()).log(System.Logger.Level.WARNING, "Could not delete " + sessionDirectory, failure);
        }
    }
}
