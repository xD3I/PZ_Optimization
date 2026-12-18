package zombie.core.logger;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.PrintStream;
import java.text.SimpleDateFormat;
import zombie.UsedFromLua;
import zombie.ZomboidFileSystem;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.util.StringUtils;

@UsedFromLua
public final class ZLogger {
   private final String name;
   private final ZLogger.OutputStreams outputStreams = new ZLogger.OutputStreams();
   private File file;
   private static final SimpleDateFormat s_logSdf = new SimpleDateFormat("dd-MM-yy HH:mm:ss.SSS");
   private static final long s_maxSizeKo = 10000L;

   public ZLogger(String name, boolean useConsole) {
      this.name = name;

      try {
         this.file = new File(LoggerManager.getLogFilePath(name));
         this.outputStreams.file = new PrintStream(this.file);
      } catch (FileNotFoundException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      if (useConsole) {
         this.outputStreams.console = System.out;
      }
   }

   public void write(String logs) {
      this.write(logs, null);
   }

   public void write(String logs, String level) {
      this.write(logs, level, false);
   }

   public void write(String logs, String level, boolean append) {
      try {
         this.writeUnsafe(logs, level, append);
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }
   }

   public synchronized void writeUnsafe(String logs, String prefix, boolean append) throws Exception {
      StringBuilder strBuilder = new StringBuilder();
      strBuilder.setLength(0);
      if (!append) {
         strBuilder.append("[").append(ZomboidFileSystem.getTimeStampStringNow(s_logSdf)).append("]");
      }

      if (!StringUtils.isNullOrEmpty(prefix)) {
         strBuilder.append("[").append(prefix).append("]");
      }

      int count = logs.length();
      if (logs.lastIndexOf(10) == logs.length() - 1) {
         count--;
      }

      if (!append) {
         strBuilder.append(" ").append(logs, 0, count).append(".");
      } else {
         strBuilder.append(logs, 0, count);
      }

      this.outputStreams.println(strBuilder.toString());
      this.checkSizeUnsafe();
   }

   public synchronized void write(Throwable ex) {
      ex.printStackTrace(this.outputStreams.file);
      this.checkSize();
   }

   public synchronized void recreateLogFile() {
      try {
         this.recreateLogFileUnsafe();
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error, "Exception thrown re-creating Log File.", new Object[0]);
      }
   }

   private synchronized void checkSize() {
      try {
         this.checkSizeUnsafe();
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error, "Exception thrown checking log file size.", new Object[0]);
      }
   }

   private synchronized void checkSizeUnsafe() throws Exception {
      long currentKo = this.file.length() / 1024L;
      if (currentKo > 10000L) {
         this.recreateLogFileUnsafe();
      }
   }

   private void recreateLogFileUnsafe() throws Exception {
      this.outputStreams.file.close();
      this.file = new File(LoggerManager.getLogFilePath(this.name));
      this.outputStreams.file = new PrintStream(this.file);
   }

   public void close() {
      this.outputStreams.file.close();
      this.outputStreams.file = null;
      this.file = null;
   }

   private static class OutputStreams {
      public PrintStream file;
      public PrintStream console;

      public void println(String str) {
         if (this.file != null) {
            this.file.println(str);
            this.file.flush();
         }

         if (this.console != null) {
            this.console.println(str);
         }
      }
   }

   private long pzoptBr558Room; // pzopt: B558, bytes that can still be written before the size has to be asked

   /** pzopt: B558, the most bytes a line can have (three a character) taken off the room first. */
   public synchronized void pzoptBr558_writeUnsafe(String logs, String prefix, boolean append) throws Exception {
      this.pzoptBr558Room -= 3L * (logs.length() + (prefix == null ? 0 : prefix.length()) + 64);
      this.pzoptStock_writeUnsafe(logs, prefix, append);
   }

   private void pzoptStock_writeUnsafe(String logs, String prefix, boolean append) throws Exception {
      throw new IllegalStateException();
   }

   /** pzopt: B558 */
   private synchronized void pzoptBr558_checkSizeUnsafe() throws Exception {
      if (this.pzoptBr558Room > 0L) {
         return;
      }
      long length = this.file.length();
      if (length / 1024L > 10000L) {
         this.recreateLogFileUnsafe();
      } else {
         this.pzoptBr558Room = 10001L * 1024L - length;
      }
   }

   /** pzopt: B558, a stack trace has an unknown length. */
   private synchronized void pzoptBr558_checkSize() {
      this.pzoptBr558Room = 0L;
      this.pzoptStock_checkSize();
   }

   private void pzoptStock_checkSize() {
      throw new IllegalStateException();
   }

}
