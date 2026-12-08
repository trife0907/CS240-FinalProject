
   package mars.mips.instructions.syscalls;
	

   import javax.sound.midi.*;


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
         long end;
         synchronized (ToneGenerator.class) {
            if (receiver == null) {
               end = -1;
            } 
            else {
               end = Math.max(synth.getMicrosecondPosition(), nextTime) + Math.max(0, duration) * 1000L;
               nextTime = end;
            }
         }
         if (end < 0) {
            Thread.sleep(duration);
         } 
         else {
            waitUntil(end - LOOKAHEAD);
         }
      }
   
       private static void playTone(byte pitch, int duration,
                         byte instrument, byte volume, boolean wait) {
         long end;
         synchronized (ToneGenerator.class) {
            if (!open()) 
               return;
            long start = Math.max(synth.getMicrosecondPosition(), nextTime);
            end = start + duration * 1000L;
            try {
               receiver.send(new ShortMessage(ShortMessage.PROGRAM_CHANGE, DEFAULT_CHANNEL, instrument, 0), start);
               receiver.send(new ShortMessage(ShortMessage.NOTE_ON, DEFAULT_CHANNEL, pitch, volume), start);
               receiver.send(new ShortMessage(ShortMessage.NOTE_OFF, DEFAULT_CHANNEL, pitch, 0), end);
            } 
                catch (InvalidMidiDataException imde) {
                  imde.printStackTrace();
                  return;
               }
            if (wait) 
               nextTime = end;
         }
         if (wait) {
            try {
               waitUntil(end - LOOKAHEAD);
            } 
                catch (InterruptedException ex) {
               }
         }
      }
   
      // Opens the shared synthesizer on first use.  Caller holds the class lock.
       private static boolean open() {
         if (receiver != null) 
            return true;
         try {
            synth = MidiSystem.getSynthesizer();
            synth.open();
            receiver = synth.getReceiver();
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
               mue.printStackTrace();
               synth = null;
               receiver = null;
               return false;
            }
      }
   
      // Sleeps until the synthesizer's clock reaches the given time.
       private static void waitUntil(long time) throws InterruptedException {
         long remaining;
         while ((remaining = time - synth.getMicrosecondPosition()) > 0) {
            Thread.sleep(Math.max(1, remaining / 1000));
         }
      }
   }
