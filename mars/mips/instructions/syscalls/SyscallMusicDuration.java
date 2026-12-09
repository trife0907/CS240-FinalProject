package mars.mips.instructions.syscalls;

import mars.ProcessingException;
import mars.ProgramStatement;
import mars.mips.hardware.RegisterFile;
import mars.simulator.Exceptions;

/** Converts a rhythmic duration in $a0 to milliseconds in $a0. */
public class SyscallMusicDuration extends AbstractSyscall {
    public SyscallMusicDuration() {
        super(38, "MusicDuration");
    }

    public void simulate(ProgramStatement statement) throws ProcessingException {
        int eighths = RegisterFile.getValue(4); // $a0
        if (eighths != 1 && eighths != 2 && eighths != 4 && eighths != 8) {
            throw new ProcessingException(statement, "Rhythmic duration must be 1, 2, 4, or 8 eighth notes.",
                    Exceptions.SYSCALL_EXCEPTION);
        }
        // A quarter note is one beat (60,000 / BPM ms) and contains two eighth notes.
        int milliseconds = (int) Math.round(30000.0 * eighths / RegisterFile.getMusicTempo());
        RegisterFile.updateRegister(4, milliseconds);
    }
}
