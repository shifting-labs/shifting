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
package io.github.shiftinglabs.shifting.app.process.impl;

import io.github.shiftinglabs.shifting.app.process.ProcessOutputSink;
import io.github.shiftinglabs.shifting.app.process.ProcessSpec;
import io.github.shiftinglabs.shifting.app.process.ProcessStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static java.util.Objects.requireNonNull;

/** Drains bounded diagnostic output and lossless protocol output independently of process ownership. */
final class ProcessOutputPump
{
    private static final Logger log = LoggerFactory.getLogger(ProcessOutputPump.class);
    private static final int BUFFER_BYTES = 8 * 1024;
    private static final int OUTPUT_QUEUE_CAPACITY = 256;

    private final String launchId;
    private final ProcessSpec spec;
    private final ProcessOutputSink output;
    private final Runnable cancel;
    private final InputStream stdout;
    private final InputStream stderr;
    private final long pid;
    private final Object outputLock = new Object();
    private final BlockingQueue<OutputChunk> outputQueue = new LinkedBlockingQueue<>(OUTPUT_QUEUE_CAPACITY);
    private final CompletableFuture<Void> stdoutDone = new CompletableFuture<>();
    private final CompletableFuture<Void> stderrDone = new CompletableFuture<>();
    private final AtomicInteger stdoutBytes = new AtomicInteger();
    private final AtomicInteger stderrBytes = new AtomicInteger();
    private final AtomicBoolean stdoutTruncated = new AtomicBoolean();
    private final AtomicBoolean stderrTruncated = new AtomicBoolean();
    private final AtomicBoolean stdoutTruncationReported = new AtomicBoolean();
    private final AtomicBoolean stderrTruncationReported = new AtomicBoolean();
    private final AtomicBoolean outputClosed = new AtomicBoolean();
    private final Thread dispatcher;

    ProcessOutputPump(String launchId, Process launcher, long pid, ProcessSpec spec, ProcessOutputSink output, Runnable cancel)
    {
        this.launchId = requireNonNull(launchId, "launchId is null");
        this.spec = requireNonNull(spec, "spec is null");
        this.output = requireNonNull(output, "output is null");
        this.cancel = requireNonNull(cancel, "cancel is null");
        this.stdout = launcher.getInputStream();
        this.stderr = launcher.getErrorStream();
        this.pid = pid;
        this.dispatcher = Thread.ofVirtual().name("bytequay-process-output-" + pid).unstarted(this::dispatchOutput);
    }

    void start()
    {
        dispatcher.start();
        Thread.ofVirtual().name("bytequay-process-stdout-" + pid).start(() -> drain(stdout, ProcessStream.STDOUT, stdoutDone));
        Thread.ofVirtual().name("bytequay-process-stderr-" + pid).start(() -> drain(stderr, ProcessStream.STDERR, stderrDone));
    }

    CompletionStage<Void> drained()
    {
        return CompletableFuture.allOf(stdoutDone, stderrDone);
    }

    void awaitDispatch()
    {
        try {
            dispatcher.join();
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    boolean stdoutTruncated()
    {
        return stdoutTruncated.get();
    }

    boolean stderrTruncated()
    {
        return stderrTruncated.get();
    }

    private void drain(InputStream stream, ProcessStream source, CompletableFuture<Void> done)
    {
        try (stream) {
            byte[] buffer = new byte[BUFFER_BYTES];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                offer(source, buffer, count);
            }
            done.complete(null);
        }
        catch (IOException e) {
            done.completeExceptionally(e);
        }
    }

    private void offer(ProcessStream source, byte[] buffer, int count)
    {
        AtomicBoolean truncated = truncated(source);
        if (truncated.get()) {
            return;
        }
        if (source == ProcessStream.STDOUT && spec.stdoutCaptureLimit().isEmpty()) {
            byte[] copy = new byte[count];
            System.arraycopy(buffer, 0, copy, 0, count);
            offerProtocol(new OutputChunk(source, copy));
            return;
        }
        AtomicInteger observed = observed(source);
        int accepted = Math.min(count, limit(source) - observed.get());
        if (accepted <= 0) {
            truncated.set(true);
            return;
        }
        byte[] copy = new byte[accepted];
        System.arraycopy(buffer, 0, copy, 0, accepted);
        synchronized (outputLock) {
            if (!outputQueue.offer(new OutputChunk(source, copy))) {
                truncated.set(true);
                return;
            }
            observed.addAndGet(accepted);
        }
        if (accepted < count) {
            truncated.set(true);
        }
    }

    private void offerProtocol(OutputChunk chunk)
    {
        try {
            // Wait outside outputLock so diagnostics can still be drained independently.
            while (!stdoutTruncated.get() && !outputClosed.get()) {
                if (outputQueue.offer(chunk, 100, TimeUnit.MILLISECONDS)) {
                    return;
                }
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stdoutTruncated.set(true);
            cancel.run();
        }
    }

    private void dispatchOutput()
    {
        try {
            while (!drainsFinished() || !outputQueue.isEmpty() || hasUnreportedTruncation()) {
                OutputChunk chunk = outputQueue.poll(100, TimeUnit.MILLISECONDS);
                if (chunk != null) {
                    output.onOutput(chunk.stream(), ByteBuffer.wrap(chunk.bytes()).asReadOnlyBuffer());
                }
                if (outputQueue.isEmpty()) {
                    reportTruncation(ProcessStream.STDOUT);
                    reportTruncation(ProcessStream.STDERR);
                }
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            stdoutTruncated.set(true);
            stderrTruncated.set(true);
            cancel.run();
        }
        catch (RuntimeException failure) {
            stdoutTruncated.set(true);
            stderrTruncated.set(true);
            log.warn("Process output consumer failed for launch {}: {}", launchId, failure.getClass().getSimpleName());
            cancel.run();
        }
    }

    private void reportTruncation(ProcessStream stream)
    {
        AtomicBoolean truncated = truncated(stream);
        AtomicBoolean reported = reported(stream);
        if (truncated.get() && reported.compareAndSet(false, true)) {
            output.onTruncated(stream);
        }
    }

    void closeStreams()
    {
        outputClosed.set(true);
        try {
            stdout.close();
        }
        catch (IOException ignored) {
            // The process already closed stdout.
        }
        try {
            stderr.close();
        }
        catch (IOException ignored) {
            // The process already closed stderr.
        }
    }

    private boolean drainsFinished()
    {
        return stdoutDone.isDone() && stderrDone.isDone();
    }

    private boolean hasUnreportedTruncation()
    {
        return stdoutTruncated.get() && !stdoutTruncationReported.get()
                || stderrTruncated.get() && !stderrTruncationReported.get();
    }

    private int limit(ProcessStream stream)
    {
        return stream == ProcessStream.STDOUT ? spec.stdoutCaptureLimit().orElseThrow() : spec.maximumStderrBytes();
    }

    private AtomicInteger observed(ProcessStream stream)
    {
        return stream == ProcessStream.STDOUT ? stdoutBytes : stderrBytes;
    }

    private AtomicBoolean truncated(ProcessStream stream)
    {
        return stream == ProcessStream.STDOUT ? stdoutTruncated : stderrTruncated;
    }

    private AtomicBoolean reported(ProcessStream stream)
    {
        return stream == ProcessStream.STDOUT ? stdoutTruncationReported : stderrTruncationReported;
    }

    private record OutputChunk(ProcessStream stream, byte[] bytes)
    {
        private OutputChunk
        {
            requireNonNull(stream, "stream is null");
            requireNonNull(bytes, "bytes is null");
        }
    }
}
