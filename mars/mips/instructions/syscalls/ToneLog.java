   package mars.mips.instructions.syscalls;

   import java.util.ArrayList;
   import java.util.List;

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

   /**
    * Record of the notes and rests scheduled by ToneGenerator, read by the
    * Music Timeline tool.  Nothing is recorded unless a listener is enabled.
    * Times are song time: microseconds from the start of the run.  The
    * preview holds the notes found by running the program silently.
    */
    public class ToneLog {
   
      /** One scheduled note or rest. */
       public static class Event {
         public final long start, end;
         public final int pitch, instrument;
         public final boolean rest;
          Event(long start, long end, int pitch, int instrument, boolean rest) {
            this.start = start;
            this.end = end;
            this.pitch = pitch;
            this.instrument = instrument;
            this.rest = rest;
         }
      }
   
      private static final int MAX_EVENTS = 20000;
      private static final List<Event> events = new ArrayList<Event>();
      private static final List<Event> preview = new ArrayList<Event>();
      private static long sampleEnd;
      private static long previewSampleEnd;
      private static volatile boolean enabled = false;
   
      /** Turns recording on or off. */
       public static void setEnabled(boolean on) {
         enabled = on;
      }
   
      /** Removes all recorded events. */
       public static synchronized void clear() {
         events.clear();
         sampleEnd = 0;
      }
   
      /** Removes the preview events. */
       public static synchronized void clearPreview() {
         preview.clear();
         previewSampleEnd = 0;
      }
   
      /** Returns a copy of the recorded events, in the order they were scheduled. */
       public static synchronized List<Event> getEvents() {
         return new ArrayList<Event>(events);
      }
   
      /** Returns a copy of the preview events. */
       public static synchronized List<Event> getPreview() {
         return new ArrayList<Event>(preview);
      }
   
      /**
       * Clears the recorded events for a new run.  With seekTo &gt; 0, the run
       * skips silently to that song time (microseconds) before playing.
       */
       public static void beginRun(long seekTo) {
         clear();
         ToneGenerator.beginRun(seekTo);
      }
   
      /**
       * Starts or ends a preview.  While it is on, notes and rests go to the
       * preview instead of being played, and take no time.
       */
       public static void setPreview(boolean on) {
         if (on) {
            clearPreview();
         }
         ToneGenerator.setPreview(on);
      }

      /** Clears loaded samples and silences sample audio when a program is assembled or reset. */
       public static void resetSamples() {
         ToneGenerator.resetSamples();
      }

      /** Resumes a sample tail if a seek reaches program completion. */
       public static void finishRun() {
         ToneGenerator.finishRun();
      }

      /** Lets pending and playing samples finish before command-line MARS exits. */
       public static void waitForSamples() {
         SamplePlayer.waitForVoices();
      }

      /** Latest sample end in the requested view, in song microseconds. */
       public static synchronized long getSampleEnd(boolean previewMode) {
         return previewMode ? previewSampleEnd : sampleEnd;
      }

       static synchronized void addSampleEnd(long end) {
         if (enabled)
            sampleEnd = Math.max(sampleEnd, end);
      }

       static synchronized void addPreviewSampleEnd(long end) {
         previewSampleEnd = Math.max(previewSampleEnd, end);
      }
   
      /**
       * Returns the song time now playing (adjusted for the synthesizer's
       * output latency), or -1 if no note of this run has played yet.
       */
       public static long getTime() {
         return ToneGenerator.getTime();
      }
   
       static synchronized void add(long start, long end, int pitch, int instrument, boolean rest) {
         if (!enabled) 
            return;
         if (events.size() >= MAX_EVENTS) 
            events.remove(0);
         events.add(new Event(start, end, pitch, instrument, rest));
      }
   
      // Ends the recorded events at song time t, when the program is stopped
      // or paused, dropping any that had not started.
       static synchronized void cut(long t) {
         sampleEnd = Math.min(sampleEnd, t);
         for (int i = events.size() - 1; i >= 0; i--) {
            Event e = events.get(i);
            if (e.start >= t) 
               events.remove(i);
            else if (e.end > t) 
               events.set(i, new Event(e.start, t, e.pitch, e.instrument, e.rest));
         }
      }
   
       static synchronized void addPreview(long start, long end, int pitch, int instrument, boolean rest) {
         if (preview.size() < MAX_EVENTS) 
            preview.add(new Event(start, end, pitch, instrument, rest));
      }
   }
