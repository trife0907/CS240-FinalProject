
   package mars.mips.instructions.syscalls;
	

   import javax.sound.midi.*;
   import mars.simulator.Simulator;


/*
Copyright (c) 2003-2007,  Pete Sanderson and Kenneth Vollmar

Developed by Pete Sanderson (psanderson@otterbein.edu)
and Kenneth Vollmar (kenvollmar@missouristate.edu)

Permission is hereby granted, free of charge, to any person obtaining 
a copy of this software and associated documentation files (the 
"Software"), to deal in the Software without restriction, including 
without limitation the rights to use, copy, modify, merge, publish, 
distribute, sublicense, and/or sell copies of the Software, and to 
permit persons to whom the Software is furnished to do so, subject 
to the following conditions:

The above copyright notice and this permission notice shall be 
included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, 
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF 
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. 
IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR 
ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF 
CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION 
WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

(MIT license, http://www.opensource.org/licenses/mit-license.html)
 */

	
  /////////////////////////////////////////////////////////////////////////
  /////////////////////////////////////////////////////////////////////////
  //
  //  The ToneGenerator and Tone classes were developed by Otterbein College
  //  student Tony Brock in July 2007.  They simulate MIDI output through the
  //  computers soundcard using classes and methods of the javax.sound.midi
  //  package.
  //
  //  Max Hailperin <max@gustavus.edu> changed the interface of the
  //  ToneGenerator class 2009-10-19 in order to
  //  (1) provide a reliable way to wait for the completion of a
  //       synchronous tone,
  //  and while he was at it,
  //  (2) improve the efficiency of asynchronous tones by using a thread
  //      pool executor, and
  //  (3) simplify the interface by removing all the unused versions
  //       that provided default values for various parameters
  //
  //  Changed 2026-12 so fast note sequences play smoothly: instead of
  //  opening a new Sequencer for every tone, one Synthesizer is opened on
  //  first use and kept open, and each note is sent to it with a timestamp
  //  on the synthesizer's own clock.  Synchronous tones and rests advance a
  //  running "next note" time rather than sleeping a fixed amount, so
  //  timing does not drift and there is no gap between consecutive notes.
  /////////////////////////////////////////////////////////////////////////
  
  
   /*
    * Plays tones on a single shared MIDI synthesizer.
    */
    class ToneGenerator {
      
      /**
      * The default pitch value for the tone: 60 / middle C.
      */    
      public final static byte DEFAULT_PITCH = 60;
      
      /**
      * The default duration of the tone: 1000 milliseconds.
      */    
      public final static int DEFAULT_DURATION = 1000;
      
      /**
      * The default instrument of the tone: 0 / piano.
      */    
      public final static byte DEFAULT_INSTRUMENT = 0;
      
      /**
      * The default volume of the tone: 100 (of 127).
      */    
      public final static byte DEFAULT_VOLUME = 100;
   
      public final static int DEFAULT_CHANNEL = 0;
   
      /**
      * How long (microseconds) before a synchronous tone or rest ends that
      * control returns to the MIPS program, so its next note is already
      * scheduled when the current one finishes.
      */
      private final static long LOOKAHEAD = 50000;
   
      private static Synthesizer synth = null;
      private static Receiver receiver = null;
   
      // Synthesizer time (microseconds) at which the last synchronous
      // tone or rest ends.  Later notes start no earlier than this.
      private static long nextTime = 0;
   
      // Thread currently waiting for a tone or rest to end, if any.  Stopping
      // the program interrupts it so Stop takes effect at once.
      private static Thread waiter = null;
      private static final Object waiterLock = new Object();
   
      // Thread that last played a note or rest, and the thread of a run that
      // was stopped.  A stopped run's thread may reach one more note or rest
      // before it ends; it is not played, so it cannot delay the next run.
      private static Thread player = null;
      private static volatile Thread stopped = null;
   
      // Latest start time of a note sent to the synthesizer.  A note sent just
      // before a stop may not have started yet; it is silenced when it does.
      private static long lastStart = 0;
   
      // Synthesizer time at which each pitch stops sounding on each MIDI
      // channel.  A note goes on a channel where its pitch is not sounding,
      // so the note-off of an earlier note cannot cut it short.
      private static final int PERCUSSION_CHANNEL = 9;
      private static final long[][] busyUntil = new long[16][128];
   
      // Song clock for the Music Timeline tool.  Song time is microseconds
      // from the start of the run.  In PREVIEW mode notes are only recorded;
      // in SKIP mode they are skipped silently until seekTarget, then played.
      private static final int LIVE = 0, SKIP = 1, PREVIEW = 2;
      private static int mode = LIVE;
      private static long seekTarget = 0;
      private static long songNext = 0;    // song time of the next note or rest, as in the preview
      private static final long UNKNOWN = Long.MIN_VALUE;
      private static long songStart = UNKNOWN;  // synthesizer time of song time 0 (may be negative), or UNKNOWN
      private static final java.util.List<long[]> held = new java.util.ArrayList<long[]>();  // {end, pitch, instrument, volume}
      private static long pausedAt = -1;   // song time where a stopped or paused run stopped, or -1

      private static final int SAMPLE_SLOTS = 16;
      private static final SamplePlayer.Sample[] samples = new SamplePlayer.Sample[SAMPLE_SLOTS];
      private static final SamplePlayer.Sample[] previewSamples = new SamplePlayer.Sample[SAMPLE_SLOTS];
      private static final java.util.List<HeldSample> heldSamples = new java.util.ArrayList<HeldSample>();
      private static final long clockOrigin = System.nanoTime();
      private static boolean sampleClock = false;  // A sample can use the song clock without a MIDI device.

      private static final class HeldSample {
         final SamplePlayer.Sample sample;
         final long start;

         HeldSample(SamplePlayer.Sample sample, long start) {
            this.sample = sample;
            this.start = start;
         }
      }
   
      static {
         Simulator.getInstance().addStopListener(
                new Simulator.StopListener() {
                   public void stopped(Simulator s) {
                     stopAll();
                  }
               });
      }

       static void checkSampleSlot(int slot) {
         if (slot < 0 || slot >= SAMPLE_SLOTS) {
            throw new IllegalArgumentException("sample slot " + slot + " is outside 0-" + (SAMPLE_SLOTS - 1));
         }
      }

       static synchronized void setSample(int slot, SamplePlayer.Sample sample) {
         (mode == PREVIEW ? previewSamples : samples)[slot] = sample;
      }

       static synchronized void hitSample(int slot) {
         checkSampleSlot(slot);
         SamplePlayer.Sample sample = (mode == PREVIEW ? previewSamples : samples)[slot];
         if (sample == null) {
            throw new IllegalArgumentException("sample slot " + slot + " has not been loaded");
         }
         if (mode == PREVIEW) {
            ToneLog.addPreviewSampleEnd(songNext + sample.duration);
            return;
         }
         if (Thread.currentThread() == stopped) {
            return;
         }
         player = Thread.currentThread();
         if (mode == SKIP && songNext < seekTarget) {
            if (songNext + sample.duration > seekTarget && heldSamples.size() < SamplePlayer.MAX_VOICES) {
               heldSamples.add(new HeldSample(sample, songNext));
            }
            return;
         }
         useSampleClock();
         if (mode == SKIP) {
            goLive();
         }
         long start = Math.max(clockMicros(), nextTime);
         if (songStart == UNKNOWN) {
            startSong(start);
         }
         scheduleSample(sample, 0, start);
      }

       private static void useSampleClock() {
         if (!sampleClock) {
            open(false); // Share the MIDI clock when available, even if a hit comes first.
            sampleClock = true;
         }
      }

       private static long fallbackClockMicros() {
         return (System.nanoTime() - clockOrigin) / 1000;
      }

       private static synchronized long clockMicros() {
         return receiver == null ? fallbackClockMicros() : synth.getMicrosecondPosition();
      }

       private static long outputLatency() {
         return receiver == null ? 0 : synth.getLatency();
      }

       private static void scheduleSample(SamplePlayer.Sample sample, long offset, long start) {
         // The MIDI clock schedules ahead of audible output by the synth's latency.
         long delay = Math.max(0, start - clockMicros() + outputLatency());
         if (SamplePlayer.schedule(sample, offset, delay)) {
            ToneLog.addSampleEnd(songNext + sample.duration - offset);
         }
      }
   
      /**
      * Produces a Tone with the specified pitch, duration, and instrument,
      * and volume, and returns immediately.
      */
       public void generateTone(byte pitch, int duration,
                         byte instrument, byte volume) {
         playTone(pitch, duration, instrument, volume, false);
      }
   
      /**
      * Produces a Tone with the specified pitch, duration, and instrument,
      * and volume, waiting for it to finish (see LOOKAHEAD).
      */
       public void generateToneSynchronously(byte pitch, int duration,
                              byte instrument, byte volume) {
         playTone(pitch, duration, instrument, volume, true);
      }
   
      /**
      * Waits for the given number of milliseconds.  If music has been
      * played, the rest is measured on the synthesizer's clock so it lines
      * up exactly with the notes around it.
      */
       public static void rest(int duration) throws InterruptedException {
         long d = Math.max(0, duration) * 1000L;
         long end;
         synchronized (ToneGenerator.class) {
            if (Thread.currentThread() == stopped) 
               return;
            if (mode != PREVIEW) 
               player = Thread.currentThread();
            if (mode != LIVE) {
               long songEnd = songNext + d;
               if (mode == PREVIEW || songEnd <= seekTarget) {
                  if (mode == PREVIEW) 
                     ToneLog.addPreview(songNext, songEnd, 0, 0, true);
                  songNext = songEnd;
                  return;
               }
               // This rest reaches the seek target: play from here on.
               goLive();
               d = songEnd - seekTarget;
            }
            if (receiver == null && !sampleClock) {
               end = -1;
               songNext += d;
            } 
            else {
               long start = Math.max(clockMicros(), nextTime);
               if (songStart == UNKNOWN) 
                  startSong(start);
               end = start + d;
               nextTime = end;
               ToneLog.add(songNext, songNext + d, 0, 0, true);
               songNext += d;
            }
         }
         if (end < 0) {
            Thread.sleep(d / 1000);
         } 
         else {
            waitUntil(end - LOOKAHEAD);
         }
      }
   
       private static void playTone(byte pitch, int duration,
                         byte instrument, byte volume, boolean wait) {
         long d = duration * 1000L;
         long end;
         synchronized (ToneGenerator.class) {
            if (Thread.currentThread() == stopped) 
               return;
            if (mode != PREVIEW) 
               player = Thread.currentThread();
            if (mode != LIVE) {
               long songEnd = songNext + d;
               if (mode == PREVIEW || songEnd <= seekTarget || (!wait && songNext < seekTarget)) {
                  if (mode == PREVIEW) 
                     ToneLog.addPreview(songNext, songEnd, pitch, instrument, false);
                  else if (songEnd > seekTarget)  // a play note still sounding at the target
                     held.add(new long[] {songEnd, pitch, instrument, volume});
                  if (wait) 
                     songNext = songEnd;
                  return;
               }
               // This note reaches the seek target: play from here on.
               goLive();
               d = songEnd - seekTarget;
            }
            boolean midiAvailable = open();
            if (!midiAvailable && !sampleClock)
               return;
            long start = Math.max(clockMicros(), nextTime);
            if (songStart == UNKNOWN) 
               startSong(start);
            end = start + d;
            if (midiAvailable)
               send(pitch, instrument, volume, start, end, songNext);
            if (wait) {
               nextTime = end;
               songNext += d;
            }
         }
         if (wait) {
            try {
               waitUntil(end - LOOKAHEAD);
            } 
                catch (InterruptedException ex) {
               }
         }
      }
   
      // Schedules one note, and records it at song time at, where the preview
      // has it, even if it starts a little late.  Caller holds the class lock.
       private static void send(int pitch, int instrument, int volume, long start, long end, long at) {
         int channel = freeChannel(pitch, start);
         try {
            receiver.send(new ShortMessage(ShortMessage.PROGRAM_CHANGE, channel, instrument, 0), start);
            receiver.send(new ShortMessage(ShortMessage.NOTE_ON, channel, pitch, volume), start);
            receiver.send(new ShortMessage(ShortMessage.NOTE_OFF, channel, pitch, 0), end);
            busyUntil[channel][pitch] = end;
         } 
             catch (InvalidMidiDataException imde) {
               imde.printStackTrace();
               return;
            }
         lastStart = Math.max(lastStart, start);
         ToneLog.add(at, at + end - start, pitch, instrument, false);
      }
   
      // Returns the lowest channel (skipping percussion) where the pitch is not
      // sounding at the given time, or else the one where it ends soonest.
      // Caller holds the class lock.
       private static int freeChannel(int pitch, long start) {
         int best = DEFAULT_CHANNEL;
         for (int c = 0; c < 16; c++) {
            if (c == PERCUSSION_CHANNEL) 
               continue;
            if (busyUntil[c][pitch] <= start) 
               return c;
            if (busyUntil[c][pitch] < busyUntil[best][pitch]) 
               best = c;
         }
         return best;
      }
   
      // Leaves SKIP mode at the seek target.  Caller holds the class lock.
       private static void goLive() {
         mode = LIVE;
         songNext = seekTarget;
         songStart = UNKNOWN;
         if (!heldSamples.isEmpty()) {
            useSampleClock();
         } else if (!sampleClock) {
            open(!held.isEmpty());
         }
      }
   
      // Fixes song time songNext at synthesizer time start.  Play notes started
      // before a seek target sound for the rest of their length from here.
      // Caller holds the class lock.
       private static void startSong(long start) {
         songStart = start - songNext;
         pausedAt = -1;
         if (receiver != null) {
            for (long[] h : held)
               send((int) h[1], (int) h[2], (int) h[3], start, songStart + h[0], songNext);
         }
         held.clear();
         for (HeldSample h : heldSamples) {
            scheduleSample(h.sample, songNext - h.start, start);
         }
         heldSamples.clear();
      }
   
      // Starts a new run of the program.  With seekTo > 0, notes and rests
      // before song time seekTo (microseconds) are skipped silently.
       static synchronized void beginRun(long seekTo) {
         if (sampleClock) {
            stopAll();
            sampleClock = false;
         }
         mode = seekTo > 0 ? SKIP : LIVE;
         seekTarget = Math.max(0, seekTo);
         songNext = 0;
         songStart = UNKNOWN;
         pausedAt = -1;
         held.clear();
         heldSamples.clear();
      }

      // A seek can land in a sample tail after the last note or rest.
       static synchronized void finishRun() {
         if (Thread.currentThread() != stopped && mode == SKIP && !heldSamples.isEmpty()) {
            goLive();
            startSong(clockMicros());
         }
      }

       static synchronized void resetSamples() {
         if (sampleClock || mode == SKIP) {
            beginRun(0);
         }
         java.util.Arrays.fill(samples, null);
         heldSamples.clear();
      }
   
      // Turns preview mode on or off: notes and rests are recorded with
      // ToneLog.addPreview but not played, and take no time.
       static synchronized void setPreview(boolean on) {
         mode = on ? PREVIEW : LIVE;
         seekTarget = 0;
         songNext = 0;
         songStart = UNKNOWN;
         pausedAt = -1;
         held.clear();
         heldSamples.clear();
         java.util.Arrays.fill(previewSamples, null);
      }
   
      // Song time now playing (allowing for the synthesizer's output
      // latency), or -1 if no note of this run has played yet.  Used by ToneLog.
       static synchronized long getTime() {
         if (mode == LIVE && songStart == UNKNOWN) 
            return pausedAt;
         if ((receiver == null && !sampleClock) || mode != LIVE)
            return -1;
         return clockMicros() - outputLatency() - songStart;
      }
   
      // Opens the shared synthesizer on first use.  Caller holds the class lock.
       private static boolean open() {
         return open(true);
      }

       private static boolean open(boolean reportFailure) {
         if (receiver != null) 
            return true;
         try {
            synth = MidiSystem.getSynthesizer();
            synth.open();
            receiver = synth.getReceiver();
            if (sampleClock && songStart != UNKNOWN) {
               long shift = synth.getMicrosecondPosition() - fallbackClockMicros();
               songStart += shift;
               if (nextTime != 0)
                  nextTime += shift;
            }
            // Keep one message queued far in the future, so the synthesizer
            // never switches to its idle mode.  Leaving idle mode can delay the
            // first notes after a pause, which put later notes out of step.
            try {
               receiver.send(new ShortMessage(ShortMessage.CONTROL_CHANGE, DEFAULT_CHANNEL, 123, 0), Long.MAX_VALUE / 2);
            } 
                catch (InvalidMidiDataException imde) {
               }
            // Let the last note finish sounding if the program exits right after it.
            Runtime.getRuntime().addShutdownHook(
                  new Thread() {
                      public void run() {
                        try {
                           waitUntil(nextTime + synth.getLatency() + 100000);
                        } 
                            catch (InterruptedException ex) {
                           }
                     }
                  });
            return true;
         } 
             catch (MidiUnavailableException mue) {
               if (reportFailure)
                  mue.printStackTrace();
               if (synth != null)
                  synth.close();
               synth = null;
               receiver = null;
               return false;
            }
      }
   
      // Called when the user stops or pauses the program: silences the
      // synthesizer (and any note about to start), marks where the song
      // stopped, lets the next run start right away, and wakes a waiting
      // tone or rest.  A paused run resumes at the song time where its next
      // note or rest was due.
       private static void stopAll() {
         synchronized (ToneGenerator.class) {
            stopped = player;
            if (sampleClock)
               SamplePlayer.stopAll();
            if (receiver != null) {
               long now = synth.getMicrosecondPosition();
               try {
                  for (int c = 0; c < 16; c++) {
                     receiver.send(new ShortMessage(ShortMessage.CONTROL_CHANGE, c, 123, 0), -1);
                     if (lastStart > now) 
                        receiver.send(new ShortMessage(ShortMessage.CONTROL_CHANGE, c, 120, 0), lastStart);
                     java.util.Arrays.fill(busyUntil[c], 0);
                  }
               } 
                   catch (InvalidMidiDataException imde) {
                  }
            }
            if (receiver != null || sampleClock) {
               if (mode == LIVE && songStart != UNKNOWN) {
                  pausedAt = Math.max(0, clockMicros() - outputLatency() - songStart);
                  ToneLog.cut(pausedAt);
                  songNext = Math.max(pausedAt, songNext);
                  songStart = UNKNOWN;
               }
               nextTime = 0;
            }
         }
         synchronized (waiterLock) {
            if (waiter != null) 
               waiter.interrupt();
         }
      }
   
      // Sleeps until the synthesizer's clock reaches the given time, or until
      // the program is stopped (InterruptedException).
       private static void waitUntil(long time) throws InterruptedException {
         synchronized (waiterLock) {
            waiter = Thread.currentThread();
         }
         try {
            if (Thread.currentThread() == stopped) 
               throw new InterruptedException();
            long remaining;
            while ((remaining = time - clockMicros()) > 0) {
               Thread.sleep(Math.max(1, remaining / 1000));
            }
         } 
         finally {
            synchronized (waiterLock) {
               waiter = null;
               Thread.interrupted(); // clear a stop that arrived just as the wait ended
            }
         }
      }
   }
