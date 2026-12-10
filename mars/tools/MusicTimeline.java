   package mars.tools;

   import java.awt.*;
   import java.awt.event.*;
   import java.util.List;
   import java.util.Observable;
   import javax.swing.*;
   import javax.swing.event.*;
   import mars.Globals;
   import mars.MIPSprogram;
   import mars.ProcessingException;
   import mars.ProgramStatement;
   import mars.mips.hardware.AddressErrorException;
   import mars.mips.hardware.RegisterFile;
   import mars.mips.instructions.BasicInstruction;
   import mars.mips.instructions.syscalls.ToneLog;
   import mars.mips.instructions.syscalls.SyscallHit;
   import mars.mips.instructions.syscalls.SyscallLoadSample;
   import mars.simulator.BackStepper;
   import mars.simulator.Simulator;
   import mars.simulator.SimulatorNotice;
   import mars.venus.FileStatus;
   import mars.venus.VenusUI;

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
    * Piano-roll timeline of the notes and rests played by the MIDI syscalls
    * (31, 32 and 33), with a playhead that follows the music as it plays.
    * After each assembly the program is run silently to preview the whole
    * song.  Clicking the timeline restarts the program and skips silently to
    * that point; Play/Pause and Restart use the Run menu's actions.
    */
    public class MusicTimeline extends AbstractMarsToolAndApplication {
   
      private static final String version = "Version 1.1";
      private static final String heading = "Music Timeline";
   
      private static final int KEY_WIDTH = 44;   // pitch labels on the left
      private static final int RULER = 20;       // time ruler at the top
      private static final int ROW = 11;         // height of one pitch row
      private static final int REST_LANE = 18;   // rests lane under the ruler
      private static final int MIN_ROWS = 13;
      private static final int PREVIEW_MAX_STEPS = 5000000;
      private static final long PREVIEW_MAX_MILLIS = 3000;
      private static final String[] NOTE_NAMES = 
         {"C", "Cs", "D", "Ds", "E", "F", "Fs", "G", "Gs", "A", "As", "B"};
   
      private Roll roll;
      private JScrollPane scroll;
      private JSlider zoom;
      private JCheckBox follow;
      private JLabel timeLabel;
      private JLabel statusLabel;
      private JButton playButton, restartButton;
      private javax.swing.Timer timer;
   
      private volatile boolean running = false;   // MIPS program executing (from Simulator notices)
      private volatile long pendingSeek = 0;      // song time the next run skips to
      private boolean seekWaiting = false;        // waiting for a stopped run to wind down before seeking
      private boolean resetWaiting = false;       // waiting for a stopped run to wind down before resetting
      private int seekTicks = 0;
      private MIPSprogram previewed = null;       // program the preview was made from
   
       public MusicTimeline(String title, String heading) {
         super(title, heading);
      }
   
       public MusicTimeline() {
         super(heading + ", " + version, heading);
      }
   
       public String getName() {
         return "Music Timeline";
      }
   
       protected JComponent buildMainDisplayArea() {
         roll = new Roll();
         scroll = new JScrollPane(roll, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                                  JScrollPane.HORIZONTAL_SCROLLBAR_ALWAYS);
         scroll.setPreferredSize(new Dimension(760, 360));
         scroll.getHorizontalScrollBar().setUnitIncrement(20);
         scroll.getVerticalScrollBar().setUnitIncrement(ROW);
      
         zoom = new JSlider(20, 400, 100);
         zoom.setToolTipText("Horizontal zoom (pixels per second)");
         zoom.addChangeListener(
                new ChangeListener() {
                   public void stateChanged(ChangeEvent e) {
                     roll.refresh();
                  }
               });
         follow = new JCheckBox("Follow playhead", true);
         timeLabel = new JLabel(formatTime(0) + " / " + formatTime(0));
         statusLabel = new JLabel(" ");
         playButton = new JButton("Play");
         playButton.setToolTipText("Run the program, or pause it while it runs");
         playButton.addActionListener(
                new ActionListener() {
                   public void actionPerformed(ActionEvent e) {
                     playPause();
                  }
               });
         restartButton = new JButton("Restart");
         restartButton.setToolTipText("Run the program again from the start");
         restartButton.addActionListener(
                new ActionListener() {
                   public void actionPerformed(ActionEvent e) {
                     seek(0);
                  }
               });
      
         Box controls = Box.createHorizontalBox();
         controls.add(playButton);
         controls.add(Box.createHorizontalStrut(5));
         controls.add(restartButton);
         controls.add(Box.createHorizontalStrut(10));
         controls.add(new JLabel("Zoom "));
         controls.add(zoom);
         controls.add(Box.createHorizontalStrut(10));
         controls.add(follow);
         controls.add(Box.createHorizontalGlue());
         controls.add(timeLabel);
      
         JPanel panel = new JPanel(new BorderLayout(5, 5));
         panel.add(scroll, BorderLayout.CENTER);
         JPanel south = new JPanel(new BorderLayout());
         south.add(controls, BorderLayout.NORTH);
         south.add(statusLabel, BorderLayout.SOUTH);
         panel.add(south, BorderLayout.SOUTH);
      
         timer = new javax.swing.Timer(33, 
                new ActionListener() {
                   public void actionPerformed(ActionEvent e) {
                     tick();
                     roll.refresh();
                  }
               });
         timer.start();
         return panel;
      }
   
      // Start listening right away so notes show up without clicking Connect first.
       protected void initializePostGUI() {
         if (isBeingUsedAsAMarsTool && connectButton != null && !connectButton.isConnected()) {
            connectButton.connect();
         }
      }
   
       protected void addAsObserver() {
         Simulator.getInstance().addObserver(this);
         ToneLog.setEnabled(true);
      }
   
       protected void deleteAsObserver() {
         Simulator.getInstance().deleteObserver(this);
         ToneLog.setEnabled(false);
      }
   
      // Track whether the program is running, and start a new run of the
      // timeline (skipping to a seek point if one is pending) when the program
      // starts from its first instruction.
       public void update(Observable resource, Object notice) {
         if (notice instanceof SimulatorNotice) {
            SimulatorNotice sn = (SimulatorNotice) notice;
            if (sn.getAction() == SimulatorNotice.SIMULATOR_START) {
               running = true;
               if (sn.getProgramCounter() == RegisterFile.getInitialProgramCounter()) {
                  ToneLog.beginRun(pendingSeek);
                  pendingSeek = 0;
               }
            } 
            else {
               running = false;
            }
         }
      }
   
      // The tool's Reset: stops the program and puts it back at its start, so
      // Play starts the song from the beginning, and previews it again.
       protected void reset() {
         ToneLog.clear();
         ToneLog.clearPreview();
         previewed = null;   // preview the assembled program again, if there is one
         pendingSeek = 0;
         VenusUI gui = Globals.getGui();
         if (running || seekWaiting) {
            if (running) 
               fire(gui.getRunStopAction());
            seekWaiting = false;
            resetWaiting = true;
            seekTicks = 0;
         } 
         else if (gui != null && gui.getRunResetAction().isEnabled()) {
            fire(gui.getRunResetAction());
         }
         roll.refresh();
      }
   
      // Runs every timer tick on the Swing thread: makes a preview after each
      // assembly, finishes a pending seek, and updates the buttons.
       private void tick() {
         VenusUI gui = Globals.getGui();
         if (gui == null || connectButton == null || !connectButton.isConnected()) 
            return;
         if (seekWaiting && !running && ++seekTicks > 2) {
            // The stopped run has wound down (and MARS has handled its end): start again.
            seekWaiting = false;
            restartRun();
         }
         if (resetWaiting && !running && ++seekTicks > 2) {
            resetWaiting = false;
            fire(gui.getRunResetAction());
         }
         int status = FileStatus.get();
         boolean paused = status == FileStatus.RUNNABLE && VenusUI.getStarted();
         if (Globals.program != null && Globals.program != previewed && !running && !seekWaiting && !resetWaiting
            && FileStatus.isAssembled() && (status == FileStatus.TERMINATED || (status == FileStatus.RUNNABLE && !paused))) {
            previewed = Globals.program;
            preview();
         }
         playButton.setText(running ? "Pause" : "Play");
         playButton.setEnabled(running || gui.getRunGoAction().isEnabled() || gui.getRunResetAction().isEnabled());
         restartButton.setEnabled(running || gui.getRunResetAction().isEnabled());
      }
   
       private void playPause() {
         VenusUI gui = Globals.getGui();
         if (running) {
            fire(gui.getRunPauseAction());
         } 
         else if (gui.getRunGoAction().isEnabled()) {
            fire(gui.getRunGoAction());
         } 
         else if (gui.getRunResetAction().isEnabled()) {
            fire(gui.getRunResetAction());
            fire(gui.getRunGoAction());
         }
      }
   
      // Restarts the program and skips silently to the given song time
      // (microseconds) before playing.  A running program is stopped first.
       private void seek(long songTime) {
         VenusUI gui = Globals.getGui();
         if (gui == null || seekWaiting || resetWaiting || !(running || gui.getRunResetAction().isEnabled())) 
            return;
         pendingSeek = Math.max(0, songTime);
         if (running) {
            fire(gui.getRunStopAction());
            seekWaiting = true;
            seekTicks = 0;
         } 
         else {
            restartRun();
         }
      }
   
       private void restartRun() {
         VenusUI gui = Globals.getGui();
         fire(gui.getRunResetAction());
         fire(gui.getRunGoAction());
      }
   
       private void fire(Action action) {
         action.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, ""));
      }
   
      // Runs the assembled program silently, as fast as possible, to record its
      // notes and rests, then resets it with the Run menu's Reset.  Stops at the
      // end of the program, at a syscall that needs input or is not supported
      // here, or after a time or step limit, keeping the notes found so far.
       private void preview() {
         ToneLog.clearPreview();
         if (Globals.getSettings().getDelayedBranchingEnabled()) {
            statusLabel.setText("No preview: turn off delayed branching to see the song before it plays.");
            return;
         }
         // A tool opened after playback needs the original PC, memory and tempo.
         if (FileStatus.get() == FileStatus.TERMINATED)
            fire(Globals.getGui().getRunResetAction());
         String stopped = null;
         int steps = 0;
         long t0 = System.currentTimeMillis();
         BackStepper backStepper = Globals.program.getBackStepper();
         boolean backStepping = backStepper != null && backStepper.enabled();
         if (backStepping) 
            backStepper.setEnabled(false);
         ToneLog.setPreview(true);
         synchronized (Globals.memoryAndRegistersLock) {
            try {
               ProgramStatement statement = Globals.memory.getStatement(RegisterFile.getProgramCounter());
               while (statement != null) {
                  if (++steps > PREVIEW_MAX_STEPS || System.currentTimeMillis() - t0 > PREVIEW_MAX_MILLIS) {
                     stopped = "the program ran too long to preview all of it";
                     break;
                  }
                  BasicInstruction instruction = (BasicInstruction) statement.getInstruction();
                  if (instruction == null) 
                     break;
                  RegisterFile.incrementPC();
                  boolean skip = false;
                  if (instruction.getName().equals("syscall")) {
                     int service = RegisterFile.getValue(2);
                     if (service == 10 || service == 17) 
                        break;
                     if (isPrintService(service)) 
                        skip = true;
                     else if (!isPreviewService(service)) {
                        stopped = "syscall " + service + " needs input or is not run in previews";
                        break;
                     }
                  }
                  if (!skip) 
                     instruction.getSimulationCode().simulate(statement);
                  statement = Globals.memory.getStatement(RegisterFile.getProgramCounter());
               }
            } 
                catch (ProcessingException pe) {
                  if (pe.errors() != null) 
                     stopped = "the program hit a runtime error";
               } 
                catch (AddressErrorException aee) {
                  stopped = "the program hit an address error";
               } 
                catch (RuntimeException re) {
                  stopped = "the program hit an error";
               } 
            finally {
               ToneLog.setPreview(false);
               if (backStepping) 
                  backStepper.setEnabled(true);
            }
         }
         fire(Globals.getGui().getRunResetAction());   // put the program back as it was after assembly
         List<ToneLog.Event> notes = ToneLog.getPreview();
         long length = ToneLog.getSampleEnd(true);
         for (ToneLog.Event e : notes) 
            length = Math.max(length, e.end);
         if (notes.isEmpty() && length == 0)
            statusLabel.setText(stopped == null ? "Preview: no notes found." : "Preview: no notes found (" + stopped + ").");
         else 
            statusLabel.setText("Preview: " + formatTime(length) + (stopped == null ? "" : ", up to where " + stopped) 
               + ".  Click the timeline to play from any point.");
      }
   
      // Output-only syscalls, skipped during a preview.
       private static boolean isPrintService(int service) {
         return (service >= 1 && service <= 4) || service == 11 || (service >= 34 && service <= 36);
      }
   
      // Syscalls run during a preview: memory allocation, time, music and random numbers.
       private static boolean isPreviewService(int service) {
         return service == 9 || (service >= 30 && service <= 33)
            || service == 37 || service == 38 || (service >= 40 && service <= 44)
            || service == SyscallLoadSample.NUMBER || service == SyscallHit.NUMBER;
      }
   
       protected void performSpecialClosingDuties() {
         timer.stop();
      }
   
       protected JComponent getHelpComponent() {
         final String helpContent =
            "Shows the notes and rests played by the note, play and rest pseudo-instructions\n"
            + "(MIDI syscalls 31, 32 and 33) as a piano roll.  Each row is a pitch, each bar is a\n"
            + "note (colored by instrument), and rests are drawn in the lane at the top.\n\n"
            + "After you assemble, the program is run silently to preview the whole song (dim bars).\n"
            + "Notes light up as they play, and the red playhead shows what is sounding now.\n\n"
            + "Play/Pause and Restart work like the Run menu's Go, Pause and Reset.  Click or drag\n"
            + "on the timeline to play from that point: the program restarts and runs silently up\n"
            + "to it.  Reset clears the played notes.  Use the slider to zoom, and uncheck Follow\n"
            + "playhead to scroll freely.";
         JButton help = new JButton("Help");
         help.addActionListener(
                new ActionListener() {
                   public void actionPerformed(ActionEvent e) {
                     JOptionPane.showMessageDialog(theWindow, helpContent);
                  }
               });
         return help;
      }
   
       private static String formatTime(long micros) {
         long ms = Math.max(0, micros) / 1000;
         return String.format("%d:%02d.%02d", ms / 60000, (ms / 1000) % 60, (ms % 1000) / 10);
      }
   
       private static String noteName(int pitch) {
         return NOTE_NAMES[pitch % 12] + (pitch / 12 - 1);
      }
   
      // The piano roll itself.
       private class Roll extends JPanel {
         private List<ToneLog.Event> events = new java.util.ArrayList<ToneLog.Event>();
         private List<ToneLog.Event> preview = new java.util.ArrayList<ToneLog.Event>();
         private long origin = 0, end, now;   // song times (microseconds); origin is always 0
         private long scrub = -1;             // song time under the mouse while seeking
         private int lo, hi;
      
          Roll() {
            setBackground(new Color(30, 30, 34));
            MouseAdapter seeker = 
                new MouseAdapter() {
                   public void mousePressed(MouseEvent e) {
                     mouseDragged(e);
                  }
                
                   public void mouseDragged(MouseEvent e) {
                     if (e.getX() >= getVisibleRect().x + KEY_WIDTH) {
                        scrub = Math.max(0, (long) (e.getX() - KEY_WIDTH) * 1000000L / zoom.getValue());
                        repaint();
                     }
                  }
                
                   public void mouseReleased(MouseEvent e) {
                     if (scrub >= 0) {
                        seek(scrub);
                        scrub = -1;
                     }
                  }
               };
            addMouseListener(seeker);
            addMouseMotionListener(seeker);
            setToolTipText("Click or drag to play from that point");
         }
      
         // Takes a new snapshot of the events and playhead, then repaints.
          void refresh() {
            events = ToneLog.getEvents();
            preview = ToneLog.getPreview();
            end = 0;
            long playedEnd = ToneLog.getSampleEnd(false);
            lo = 128;
            hi = -1;
            for (ToneLog.Event e : events) {
               playedEnd = Math.max(playedEnd, e.end);
               if (!e.rest) {
                  lo = Math.min(lo, e.pitch);
                  hi = Math.max(hi, e.pitch);
               }
            }
            end = Math.max(playedEnd, ToneLog.getSampleEnd(true));
            for (ToneLog.Event e : preview) {
               end = Math.max(end, e.end);
               if (!e.rest) {
                  lo = Math.min(lo, e.pitch);
                  hi = Math.max(hi, e.pitch);
               }
            }
            if (hi < 0) {
               lo = 60;
               hi = 72;
            }
            lo = Math.max(0, lo - 2);
            hi = Math.min(127, hi + 2);
            while (hi - lo + 1 < MIN_ROWS) {
               if (lo > 0) 
                  lo--;
               if (hi < 127 && hi - lo + 1 < MIN_ROWS) 
                  hi++;
            }
            long t = ToneLog.getTime();
            now = ((events.isEmpty() && playedEnd == 0) || t < 0) ? -1 : Math.min(Math.max(t, 0), playedEnd);
         
            Dimension size = new Dimension(xOf(end) + 200, RULER + (hi - lo + 1) * ROW + REST_LANE);
            if (!size.equals(getPreferredSize())) {
               setPreferredSize(size);
               revalidate();
            }
            if (now >= 0) {
               timeLabel.setText(formatTime(now - origin) + " / " + formatTime(end - origin));
               if (follow.isSelected() && running && now < end) {
                  Rectangle vis = getVisibleRect();
                  int px = xOf(now);
                  if (px < vis.x + KEY_WIDTH || px > vis.x + vis.width - 40) {
                     scrollRectToVisible(new Rectangle(px - KEY_WIDTH - 20, vis.y, vis.width, vis.height));
                  }
               }
            } 
            else {
               timeLabel.setText(formatTime(0) + " / " + formatTime(end - origin));
            }
            repaint();
         }
      
          private int xOf(long time) {
            return KEY_WIDTH + (int) ((time - origin) * zoom.getValue() / 1000000L);
         }
      
          private int yOf(int pitch) {
            return RULER + REST_LANE + (hi - pitch) * ROW;
         }
      
          protected void paintComponent(Graphics g0) {
            super.paintComponent(g0);
            Graphics2D g = (Graphics2D) g0;
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Rectangle vis = getVisibleRect();
            int width = Math.max(getWidth(), vis.x + vis.width);
            int restY = RULER;
            int bottom = yOf(lo - 1);
            int pps = zoom.getValue();
         
            // Pitch rows: black keys darker, a line under every C.
            for (int p = lo; p <= hi; p++) {
               int y = yOf(p);
               g.setColor(NOTE_NAMES[p % 12].length() > 1 ? new Color(24, 24, 28) : new Color(38, 38, 44));
               g.fillRect(0, y, width, ROW);
               if (p % 12 == 0) {
                  g.setColor(new Color(70, 70, 80));
                  g.drawLine(0, y + ROW - 1, width, y + ROW - 1);
               }
            }
            g.setColor(new Color(45, 40, 40));
            g.fillRect(0, restY, width, REST_LANE);
         
            // Grid: a line every second, fainter lines every quarter second when zoomed in.
            long step = pps >= 160 ? 250000L : (pps >= 60 ? 500000L : 1000000L);
            for (long t = 0; xOf(origin + t) < width; t += step) {
               int x = xOf(origin + t);
               g.setColor(t % 1000000L == 0 ? new Color(85, 85, 95) : new Color(55, 55, 62));
               g.drawLine(x, RULER, x, bottom);
            }
         
            // Rests and notes: the preview dimmed, with the notes played so far on top.
            g.setFont(getFont().deriveFont(10f));
            drawEvents(g, preview, true, restY);
            drawEvents(g, events, false, restY);
         
            // Playhead.
            if (now >= 0) {
               int x = xOf(now);
               g.setColor(new Color(255, 70, 70));
               g.drawLine(x, vis.y + RULER, x, bottom);
            }
            if (scrub >= 0) {
               int x = xOf(scrub);
               g.setColor(new Color(255, 210, 80));
               g.drawLine(x, vis.y, x, bottom);
            }
         
            // Time ruler, kept at the top while scrolling vertically.
            g.setColor(new Color(50, 50, 58));
            g.fillRect(0, vis.y, width, RULER);
            g.setColor(new Color(170, 170, 180));
            for (long t = 0; xOf(origin + t) < width; t += 1000000L) {
               int x = xOf(origin + t);
               g.drawLine(x, vis.y + RULER - 5, x, vis.y + RULER);
               g.drawString((t / 1000000L) + "s", x + 2, vis.y + RULER - 7);
            }
            if (now >= 0) {
               int x = xOf(now);
               g.setColor(new Color(255, 70, 70));
               g.fillPolygon(new int[] {x - 5, x + 5, x}, new int[] {vis.y + RULER - 8, vis.y + RULER - 8, vis.y + RULER}, 3);
            }
         
            // Pitch labels, kept at the left while scrolling horizontally.
            g.setColor(new Color(50, 50, 58));
            g.fillRect(vis.x, RULER, KEY_WIDTH, bottom - RULER);
            for (int p = lo; p <= hi; p++) {
               int y = yOf(p);
               boolean black = NOTE_NAMES[p % 12].length() > 1;
               g.setColor(black ? new Color(20, 20, 22) : new Color(225, 225, 230));
               g.fillRect(vis.x, y, KEY_WIDTH - 4, ROW - 1);
               if (!black) {
                  g.setColor(p % 12 == 0 ? Color.BLACK : Color.GRAY);
                  g.drawString(noteName(p), vis.x + 3, y + ROW - 3);
               }
            }
            g.setColor(new Color(200, 190, 190));
            g.drawString("rest", vis.x + 3, restY + REST_LANE - 5);
            g.setColor(new Color(50, 50, 58));
            g.fillRect(vis.x, vis.y, KEY_WIDTH, RULER);
         
            if (events.isEmpty() && preview.isEmpty() && end == 0) {
               g.setColor(new Color(170, 170, 180));
               g.setFont(getFont());
               g.drawString("Assemble or run a program that uses note, play, rest or hit to see its timing.", vis.x + KEY_WIDTH + 12, vis.y + RULER + 24);
            }
         }
      
          private void drawEvents(Graphics2D g, List<ToneLog.Event> list, boolean dim, int restY) {
            FontMetrics fm = g.getFontMetrics();
            for (ToneLog.Event e : list) {
               int x = xOf(e.start);
               int w = Math.max(2, xOf(e.end) - x);
               if (e.rest) {
                  g.setColor(dim ? new Color(62, 56, 56) : new Color(90, 80, 80));
                  g.fillRoundRect(x + 1, restY + 3, w - 2, REST_LANE - 6, 6, 6);
                  if (w > fm.stringWidth("rest") + 6) {
                     g.setColor(new Color(200, 190, 190));
                     g.drawString("rest", x + 4, restY + REST_LANE - 5);
                  }
                  continue;
               }
               int y = yOf(e.pitch);
               boolean playing = !dim && now >= e.start && now < e.end;
               Color c = Color.getHSBColor((0.55f + e.instrument * 0.137f) % 1f, playing ? 0.35f : 0.6f, dim ? 0.45f : 0.95f);
               g.setColor(c);
               g.fillRoundRect(x, y + 1, w, ROW - 2, 5, 5);
               g.setColor(playing ? Color.WHITE : c.darker());
               g.drawRoundRect(x, y + 1, w, ROW - 2, 5, 5);
               String label = noteName(e.pitch);
               if (w > fm.stringWidth(label) + 6) {
                  g.setColor(Color.BLACK);
                  g.drawString(label, x + 3, y + ROW - 3);
               }
            }
         }
      }
   }
