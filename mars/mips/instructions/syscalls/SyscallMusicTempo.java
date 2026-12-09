package mars.mips.instructions.syscalls;

import mars.ProcessingException;
import mars.ProgramStatement;
import mars.mips.hardware.RegisterFile;
import mars.simulator.Exceptions;

/** Sets the music tempo in quarter-note beats per minute. */
public class SyscallMusicTempo extends AbstractSyscall {
    public SyscallMusicTempo() {
        super(37, "MusicTempo");
    }

    public void simulate(ProgramStatement statement) throws ProcessingException {
        int bpm = RegisterFile.getValue(4); // $a0
        if (bpm < 1 || bpm > 65535) {
            throw new ProcessingException(statement, "Tempo must be between 1 and 65535 BPM.",
                    Exceptions.SYSCALL_EXCEPTION);
        }
        RegisterFile.setMusicTempo(bpm);
    }
}
