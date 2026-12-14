# MIPS Music Editor (MARS fork, CS 240 final project)

This fork of MARS 4.5, the MIPS Assembler and Runtime Simulator, turns MIPS assembly into a small music editor. New pseudo-instructions such as `note C4,quarter`, `play`, `rest`, `tempo`, `instrument`, `volume`, `loadsample` and `hit` hide the register setup and sound syscalls behind one readable line. A **Music Timeline** tool shows the song as a piano roll and highlights notes as they play.

The full language reference is in [MUSIC.md](MUSIC.md).

## Requirements

- A JDK (tested with JDK 25 on Windows 11).
- Speakers or headphones. MIDI uses Java's built-in synthesizer, so nothing else needs to be installed.

## Build

The checked-in `.class` files and `CreateMarsJar.bat` are out of date. Build from source into an `out` folder instead.

PowerShell:

```powershell
Get-ChildItem -Recurse -Filter *.java -Path mars | ForEach-Object FullName | Set-Content -Encoding ascii sources.txt
Add-Content -Encoding ascii sources.txt (Resolve-Path Mars.java).Path
javac -nowarn -encoding UTF-8 -d out "@sources.txt"
Copy-Item *.txt,*.properties,*.xml out
Copy-Item images,help -Recurse out
```

Bash (Git Bash, macOS, Linux):

```sh
find mars Mars.java -name '*.java' > sources.txt
javac -nowarn -encoding UTF-8 -d out @sources.txt
cp *.txt *.properties *.xml out/ && cp -r images help out/
```

## Run

Open the editor (GUI):

```powershell
java -cp out Mars
```

Then open a program such as `examples/sample-playback.asm`, press **Assemble** and **Go**. Open **Tools > Music Timeline** to see the piano roll, preview the song, seek, pause and restart.

Run a program from the command line, without the GUI:

```powershell
java -cp out Mars nc examples/sample-playback.asm
```

`nc` hides the copyright banner. Add `a` (`java -cp out Mars a nc file.asm`) to assemble only, which is a quick way to check note names and operands without playing anything.

## A first song

```
.text
	tempo 100
	instrument 0          # piano
	volume 100
	note C4,quarter
	note E4,quarter
	note G4,quarter
	play C4,half          # play does not wait,
	play E4,half          # so these three notes
	note G4,half          # sound together as a chord
	rest quarter
	li $v0,10
	syscall
```

## Where to look in the code

| File | What it does |
|---|---|
| `PseudoOps.txt` (end of file) | Defines each music pseudo-op as the real MIPS instructions it expands to. |
| `mars/assembler/Tokenizer.java` | Turns note names (`C4`, `Fs3`, `Bb2`) into MIDI pitches and named durations (`quarter`) into the rhythm forms of `note`, `play` and `rest`. |
| `mars/mips/instructions/syscalls/ToneGenerator.java` | One shared MIDI synthesizer. Schedules every note on the synthesizer's clock so timing does not drift. |
| `mars/mips/instructions/syscalls/SyscallMusicTempo.java`, `SyscallMusicDuration.java` | Syscalls 37 and 38: set the tempo and turn a named duration into milliseconds. |
| `mars/mips/instructions/syscalls/SyscallLoadSample.java`, `SyscallHit.java`, `SamplePlayer.java` | Syscalls 61 and 62: load a WAV into a slot and trigger it. |
| `mars/mips/instructions/syscalls/ToneLog.java` | Records every note and rest for the timeline. |
| `mars/tools/MusicTimeline.java` | The Music Timeline tool. |

## Tests

We wrote 18 small test programs and ran each with `java -cp out Mars nc test.asm`. Each one prints a value the test checks (the pitch left in `$a0`, the duration in `$a1`, or elapsed time from syscall 30), or is expected to stop with a specific error. All tests use volume 0 so they run quietly.

Results below are from 13 December 2026 on Windows 11 with JDK 25. Timing tests were run 3 times each.

| # | Test | Kind | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | `t01_note_names`: `C4 A4 Fs3 Bb2 G9 c0 Cb4 Bs3` | Normal | 60 69 54 46 127 12 59 60 | 60 69 54 46 127 12 59 60 | Pass |
| 2 | `t02_note_above_127`: `note Gs9,100` | Edge | Assembly error, pitch 128 above 127 | `Invalid note name "Gs9": MIDI pitch 128 is above 127 (highest named note is G9)` | Pass |
| 3 | `t03_bad_letter`: `note H4,100` | Edge | Assembly error | `Invalid note name "H4": a note name must start with a letter A-G` | Pass |
| 4 | `t04_hash_sharp`: `note C#4,100` | Edge | Error, not a wrong pitch (`#` starts a comment) | `Invalid note name "C": expected letter A-G, optional s (sharp) or b (flat), then octave 0-9` | Pass |
| 5 | `t05_tempo_durations`: named durations at 120, 60, 90 and 7 BPM, plus `Quarter` | Normal | 250 500 1000 2000 1000 333 34286 8571 | 250 500 1000 2000 1000 333 34286 8571 | Pass |
| 6 | `t06_tempo_zero`: `tempo 0` | Edge | Runtime error | `Tempo must be between 1 and 65535 BPM.` | Pass |
| 7 | `t07_tempo_max`: `eighth` and `whole` at 65535 BPM | Edge | 0 and 4 ms (rounded) | 0 4 | Pass (see limitations) |
| 8 | `t08_melody_timing`: four 250 ms notes and a 500 ms rest, first sound of the run | Normal | About 1450 to 1500 ms | 1554, 1588, 1594 ms | Pass, with about 100 ms synthesizer startup |
| 9 | `t08_melody_timing_warm`: same, after a warm-up note | Normal | About 1450 to 1500 ms | 1487, 1488, 1489 ms | Pass |
| 10 | `t09_chord`: `play C4` `play E4` `note G4`, 500 ms each, first sound of the run | Normal | About 450 to 500 ms, not 1500 | 597, 601, 604 ms | Pass, with about 100 ms synthesizer startup |
| 11 | `t09_chord_warm`: same, after a warm-up note | Normal | About 450 to 500 ms | 451, 454, 458 ms | Pass |
| 12 | `t10_eqv_and_numbers`: `.eqv MIDDLE 60`, then pitches `MIDDLE`, `0`, `127` | Normal | 60 0 127 | 60 0 127 | Pass |
| 13 | `t11_four_operand_note`: `note C4,1,40,0` then `note D4,1` | Normal | Instrument 40 and volume 0 stay set | 40 0 | Pass |
| 14 | `t12_rest_rhythm_timing`: `rest whole` at 240 BPM | Normal | About 1000 ms | 1001, 1001, 1003 ms | Pass |
| 15 | `t13_sample_missing`: `loadsample` of a file that does not exist | Edge | Runtime error naming the file | `loadsample: WAV file not found: ...\samples\missing.wav` | Pass |
| 16 | `t14_sample_ok`: load a 16-bit WAV, `hit` it twice | Normal | Prints `ok` | `ok` | Pass |
| 17 | `t15_sample_8bit`: `loadsample` of an 8-bit WAV | Edge | Runtime error about the format | `loadsample: unsupported WAV format ... Use 16-bit signed PCM WAV in mono or stereo.` | Pass |
| 18 | `t16_note_too_few_operands`: `note C4` | Edge | Assembly error | `"note": Too few or incorrectly formatted operands.` | Pass |

All 18 tests pass. `examples/sample-playback.asm` also runs without errors.

`note` returns to the program about 50 ms before the note ends so the next note can be scheduled in time, which is why the timing tests finish slightly under the ideal length. These tests run from the command line, so they do not cover the Music Timeline. Check it by hand in the GUI: preview, Play/Pause, Restart, Reset, seek, and Follow playhead. They also cannot hear the sound, so listen to `examples/sample-playback.asm` and the first song above to confirm audio.

## Known limitations

- The first note of a run waits about 100 to 150 ms while Java opens the synthesizer (tests 8 and 10).
- At very fast tempos, named durations round to 0 ms (an `eighth` at 65535 BPM).
- Sharps are written `s` (`Fs3`), because `#` starts a comment in MARS.
- MIDI and WAV samples use separate Java Sound devices, so their alignment can differ slightly by computer.
- The timeline draws MIDI notes and rests only, not WAV samples.

## Credits

Built on [MARS](https://github.com/dpetersanderson/MARS) by Pete Sanderson and Ken Vollmar (MIT license, see `MARSlicense.txt`). Sound uses Java Sound (`javax.sound.midi` and `javax.sound.sampled`). The original MARS README is in [README.md](README.md).
