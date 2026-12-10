package mars.mips.instructions.syscalls;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import javax.sound.sampled.UnsupportedAudioFileException;
import mars.Globals;
import mars.ProcessingException;
import mars.ProgramStatement;
import mars.assembler.SourceLine;
import mars.mips.hardware.AddressErrorException;
import mars.mips.hardware.RegisterFile;
import mars.simulator.Exceptions;

/** Loads a WAV file into $a0's slot from the path string at $a1. */
public class SyscallLoadSample extends AbstractSyscall {
    public static final int NUMBER = 61;

    public SyscallLoadSample() {
        super(NUMBER, "LoadSample");
    }

    public void simulate(ProgramStatement statement) throws ProcessingException {
        int slot = RegisterFile.getValue(4);
        String filename = readPath(statement, RegisterFile.getValue(5));
        try {
            ToneGenerator.checkSampleSlot(slot);
            if (filename.isEmpty()) {
                throw new IllegalArgumentException("sample path is empty");
            }
            Path path = Paths.get(filename);
            if (!path.isAbsolute()) {
                path = sourceDirectory(statement).resolve(path);
            }
            ToneGenerator.setSample(slot, SamplePlayer.read(path.normalize()));
        } catch (NoSuchFileException error) {
            throw sampleError(statement, "WAV file not found: " + error.getFile());
        } catch (UnsupportedAudioFileException error) {
            throw sampleError(statement, "unsupported WAV format for \"" + filename
                    + "\". Use 16-bit signed PCM WAV in mono or stereo.");
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            throw sampleError(statement, error.getMessage());
        }
    }

    private String readPath(ProgramStatement statement, int address) throws ProcessingException {
        StringBuilder path = new StringBuilder();
        try {
            for (int i = 0; i < 4096; i++) {
                int character = Globals.memory.getByte(address + i);
                if (character == 0) {
                    return path.toString();
                }
                path.append((char) character);
            }
        } catch (AddressErrorException error) {
            throw new ProcessingException(statement, error);
        }
        throw sampleError(statement, "sample path must be null-terminated within 4096 bytes");
    }

    private Path sourceDirectory(ProgramStatement statement) {
        String filename = statement.getSourceFile();
        if (statement.getSourceMIPSprogram() != null) {
            List<SourceLine> lines = statement.getSourceMIPSprogram().getSourceLineList();
            int line = statement.getSourceLine();
            if (lines != null && line > 0 && line <= lines.size()) {
                filename = lines.get(line - 1).getFilename(); // Also works inside .include files.
            }
        }
        if (filename == null || filename.isEmpty()) {
            throw new IllegalArgumentException("cannot resolve a relative sample path without an assembly file");
        }
        return Paths.get(filename).toAbsolutePath().getParent();
    }

    private ProcessingException sampleError(ProgramStatement statement, String message) {
        return new ProcessingException(statement, "loadsample: " + message, Exceptions.SYSCALL_EXCEPTION);
    }
}
