package mars.mips.instructions.syscalls;

import mars.ProcessingException;
import mars.ProgramStatement;
import mars.mips.hardware.RegisterFile;
import mars.simulator.Exceptions;

/** Starts the sample in $a0's slot without advancing the song clock. */
public class SyscallHit extends AbstractSyscall {
    public static final int NUMBER = 62;

    public SyscallHit() {
        super(NUMBER, "Hit");
    }

    public void simulate(ProgramStatement statement) throws ProcessingException {
        try {
            ToneGenerator.hitSample(RegisterFile.getValue(4));
        } catch (IllegalArgumentException error) {
            throw new ProcessingException(statement, "hit: " + error.getMessage(), Exceptions.SYSCALL_EXCEPTION);
        }
    }
}
