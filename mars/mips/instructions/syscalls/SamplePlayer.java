package mars.mips.instructions.syscalls;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.UnsupportedAudioFileException;
import mars.util.SystemIO;

/** Loads PCM data and plays independent copies on Java Sound clips. */
final class SamplePlayer {
    private static final int MAX_SECONDS = 10;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int MAX_VOICES = 32;
    private static final Set<Voice> voices = new HashSet<Voice>();
    private static final ScheduledThreadPoolExecutor workers = new ScheduledThreadPoolExecutor(2, task -> {
        Thread thread = new Thread(task, "MARS sample audio");
        thread.setDaemon(true);
        return thread;
    });

    static {
        workers.setRemoveOnCancelPolicy(true);
    }

    static final class Sample {
        final Path path;
        final AudioFormat format;
        final byte[] pcm;
        final long duration;

        Sample(Path path, AudioFormat format, byte[] pcm) {
            this.path = path;
            this.format = format;
            this.pcm = pcm;
            int frames = pcm.length / format.getFrameSize();
            duration = (long) Math.ceil(frames * 1_000_000.0 / format.getFrameRate());
        }

        int frameAt(long micros) {
            return (int) (micros * (double) format.getFrameRate() / 1_000_000);
        }
    }

    private static final class Voice {
        Clip clip;
        Future<?> task;
    }

    private SamplePlayer() {}

    static Sample read(Path path) throws IOException, UnsupportedAudioFileException {
        try (BufferedInputStream file = new BufferedInputStream(Files.newInputStream(path))) {
            if (!AudioFileFormat.Type.WAVE.equals(AudioSystem.getAudioFileFormat(file).getType())) {
                throw new UnsupportedAudioFileException("expected a WAV file");
            }
            try (AudioInputStream audio = AudioSystem.getAudioInputStream(file)) {
                AudioFormat format = audio.getFormat();
                int channels = format.getChannels();
                if (!AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding())
                        || format.getSampleSizeInBits() != 16 || format.isBigEndian()
                        || (channels != 1 && channels != 2) || format.getFrameSize() != 2 * channels
                        || !Float.isFinite(format.getFrameRate()) || format.getFrameRate() <= 0) {
                    throw new UnsupportedAudioFileException("expected 16-bit signed PCM WAV in mono or stereo");
                }
                int limit = (int) Math.min(MAX_BYTES,
                        Math.floor(format.getFrameRate() * MAX_SECONDS) * format.getFrameSize());
                if (audio.getFrameLength() > limit / format.getFrameSize()) {
                    throw new IOException("sample exceeds 10 seconds or 4 MiB of PCM data");
                }
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = audio.read(buffer)) != -1) {
                    if (count > limit - data.size()) {
                        throw new IOException("sample exceeds 10 seconds or 4 MiB of PCM data");
                    }
                    data.write(buffer, 0, count);
                }
                if (data.size() == 0 || (audio.getFrameLength() != AudioSystem.NOT_SPECIFIED
                        && audio.getFrameLength() != data.size() / format.getFrameSize())) {
                    throw new IOException("sample is empty or truncated");
                }
                return new Sample(path, format, data.toByteArray());
            }
        }
    }

    /** Queue immediately so opening the clip can happen before its scheduled start. */
    static synchronized boolean schedule(Sample sample, long offset, long delay) {
        if (voices.size() >= MAX_VOICES) {
            SystemIO.printString("Sample playback: too many overlapping hits (limit " + MAX_VOICES + ").\n");
            return false;
        }
        long start = System.nanoTime() + TimeUnit.MICROSECONDS.toNanos(delay);
        Voice voice = new Voice();
        voices.add(voice);
        voice.task = workers.submit(() -> prepare(voice, sample, offset, start));
        return true;
    }

    private static void prepare(Voice voice, Sample sample, long offset, long start) {
        Clip clip = null;
        try {
            clip = AudioSystem.getClip();
            clip.open(sample.format, sample.pcm, 0, sample.pcm.length);
            clip.setFramePosition(sample.frameAt(offset));
            clip.addLineListener(event -> {
                if (event.getType() == LineEvent.Type.STOP) {
                    closeVoice(voice);
                }
            });
            synchronized (SamplePlayer.class) {
                if (voices.contains(voice)) {
                    voice.clip = clip;
                    voice.task = workers.schedule(() -> startVoice(voice, sample),
                            Math.max(0, start - System.nanoTime()), TimeUnit.NANOSECONDS);
                    clip = null; // Ownership moved to the voice.
                }
            }
        } catch (LineUnavailableException | RuntimeException error) {
            reportFailure(voice, sample, error);
        } finally {
            if (clip != null) {
                clip.close();
            }
        }
    }

    private static synchronized void startVoice(Voice voice, Sample sample) {
        if (voices.contains(voice)) {
            try {
                voice.clip.start();
            } catch (RuntimeException error) {
                reportFailure(voice, sample, error);
            }
        }
    }

    private static synchronized void reportFailure(Voice voice, Sample sample, Exception error) {
        if (voices.contains(voice)) {
            SystemIO.printString("Could not play sample \"" + sample.path + "\": " + error.getMessage() + "\n");
            closeVoice(voice);
        }
    }

    private static synchronized void closeVoice(Voice voice) {
        if (voices.remove(voice)) {
            voice.task.cancel(false);
            if (voice.clip != null) {
                voice.clip.close();
            }
            SamplePlayer.class.notifyAll();
        }
    }

    static synchronized void stopAll() {
        for (Voice voice : new ArrayList<Voice>(voices)) {
            closeVoice(voice);
        }
    }

    static synchronized void waitForVoices() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(MAX_SECONDS + 2);
        try {
            while (!voices.isEmpty() && System.nanoTime() < deadline) {
                TimeUnit.NANOSECONDS.timedWait(SamplePlayer.class, deadline - System.nanoTime());
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            stopAll();
        }
    }
}
