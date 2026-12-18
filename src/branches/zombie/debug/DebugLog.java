package zombie.debug;

import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import pl.mjaron.tinyloki.ILogStream;
import pl.mjaron.tinyloki.Labels;
import pl.mjaron.tinyloki.StreamSet;
import pl.mjaron.tinyloki.TinyLoki;
import zombie.DebugFileWatcher;
import zombie.GameTime;
import zombie.HiddenFromLua;
import zombie.PredicatedFileWatcher;
import zombie.UsedFromLua;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.core.logger.LoggerManager;
import zombie.core.logger.ZLogger;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.statistics.StatisticManager;
import zombie.ui.UIDebugConsole;
import zombie.util.StringUtils;
import zombie.util.lambda.PZOptional;
import zombie.util.list.PZArrayUtil;

@UsedFromLua
public final class DebugLog {
   private static volatile DebugLog instance;
   private static final Object instanceLock = new Object();
   private boolean initialized;
   private boolean logTraceFileLocationEnabled;
   private boolean logTimeMsEnabled;
   private boolean logServerTimeMsEnabled;
   private final DebugLog.OutputStreamWrapper stdOut = new DebugLog.OutputStreamWrapper(System.out);
   private final DebugLog.OutputStreamWrapper stdErr = new DebugLog.OutputStreamWrapper(System.err);
   private final PrintStream originalOut = new PrintStream(this.stdOut, true);
   private final PrintStream originalErr = new PrintStream(this.stdErr, true);
   private final PrintStream GeneralErr = new DebugLogStream(this.originalErr, this.originalErr, this.originalErr, LogSeverity.All);
   private ZLogger logFileLogger;
   private final DebugLogCfgFile dbgCfgFile = new DebugLogCfgFile();
   private PredicatedFileWatcher debugCfgFileWatcher;
   private String debugCfgFileWatcherPath;
   private boolean lokiInit;
   private TinyLoki loki;
   private StreamSet logSet;
   private ILogStream errorStream;
   private PrintStream recordingOut;

   public static DebugLog getInstance() {
      if (instance == null) {
         synchronized (instanceLock) {
            if (instance == null) {
               instance = new DebugLog();
            }
         }
      }

      return instance;
   }

   private DebugLog() {
   }

   public static void setDefaultLogSeverity() {
      LogSeverity logSeverity = getDefaultLogSeverity();

      for (DebugType debugType : DebugType.values()) {
         if ((debugType != DebugType.DetailedInfo || Core.debug) && logSeverity.ordinal() < debugType.getLogSeverity().ordinal()) {
            debugType.setLogSeverity(logSeverity);
         }
      }
   }

   private static LogSeverity getDefaultLogSeverity() {
      if (Core.debug) {
         return LogSeverity.General;
      } else {
         return GameServer.server ? LogSeverity.Warning : LogSeverity.Off;
      }
   }

   public static void printLogLevels() {
      DebugType.General.println("You can setup the log levels in the " + getConfigFileName() + " file");
      DebugType.DetailedInfo.println("log config path: " + getConfigFilePath());
      DebugType.General.println("Logs configuration:");

      for (LogSeverity logSeverity : (LogSeverity[])PZArrayUtil.filtered(LogSeverity.values(), t -> t != LogSeverity.Off)) {
         for (DebugType type : (DebugType[])PZArrayUtil.filtered(DebugType.values(), t -> t.getLogSeverity() == logSeverity)) {
            DebugType.General.println("%12s: %s", new Object[]{type.name(), type.getLogSeverity()});
            IDebugTypeCategory<?> subCategory = type.getSubCategory();
            if (subCategory != null) {
               for (Object subEntry : subCategory.enabledValues()) {
                  DebugType.General.println("%12s.%s: %s", new Object[]{type.name(), subCategory.nameOfEntryObject(subEntry), type.getLogSeverity()});
               }
            }
         }
      }

      LogSeverity defaultLogSeverity = getDefaultLogSeverity();
      DebugType.General.println("%12s: %s", new Object[]{"Default", defaultLogSeverity});
   }

   public static boolean isEnabled(DebugType type) {
      return type.isEnabled();
   }

   public static boolean isLogEnabled(DebugType type, LogSeverity logSeverity) {
      return type.isEnabled(logSeverity);
   }

   public String formatLogStringForConsole(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String outputStrRaw = String.valueOf(output);
      String subTypeStr = this.getSubTypeStr(outputStrRaw);
      String outputStr = subTypeStr != null ? outputStrRaw.substring(1 + subTypeStr.length() + 1) : outputStrRaw;
      return String.format(
         "%s%s%s%s%s%s> %s",
         logSeverity.logPrefix,
         StringUtils.leftJustify(getDebugTypeString(debugType, subTypeStr), 12),
         " f:" + IsoWorld.instance.getFrameNo(),
         this.shouldLogIncludeTimeMs() ? " t:" + generateCurrentTimeMillisStr() : "",
         this.shouldLogIncludeServerTime() ? " st:" + generateCurrentServerTimeMillisStr() : "",
         !StringUtils.isNullOrEmpty(callerAffix) ? " at " + callerAffix : "",
         outputStr
      );
   }

   public String formatLogStringForLogFile(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String outputStrRaw = String.valueOf(output);
      String subTypeStr = this.getSubTypeStr(outputStrRaw);
      String outputStr = subTypeStr != null ? outputStrRaw.substring(1 + subTypeStr.length() + 1) : outputStrRaw;
      return String.format(
         "%s%s%s%s%s%s> %s",
         logSeverity.logPrefix,
         StringUtils.leftJustify(getDebugTypeString(debugType, subTypeStr), 12),
         " f:" + IsoWorld.instance.getFrameNo(),
         this.shouldLogIncludeTimeMs() ? " t:" + generateCurrentTimeMillisStr() : "",
         this.shouldLogIncludeServerTime() ? " st:" + generateCurrentServerTimeMillisStr() : "",
         !StringUtils.isNullOrEmpty(callerAffix) ? " at " + callerAffix : "",
         outputStr
      );
   }

   public String formatLogStringAnimationRecordingFile(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String outputStrRaw = String.valueOf(output).replace("\r\n", "\n").replace("\n", "%0A").replace("\"", "%22");
      String subTypeStr = this.getSubTypeStr(outputStrRaw);
      String outputStr = subTypeStr != null ? outputStrRaw.substring(1 + subTypeStr.length() + 1) : outputStrRaw;
      return String.format(
         "%s,%s,\"%s\",%s,%s,\"%s%s%s> %s\"",
         IsoWorld.instance.getFrameNo(),
         generateCurrentTimeMillisStr(),
         generateCurrentServerTimeMillisStr(),
         getDebugTypeString(debugType, subTypeStr),
         logSeverity,
         logSeverity.logPrefix,
         Objects.requireNonNullElse(debugType, DebugType.General),
         !StringUtils.isNullOrEmpty(callerAffix) ? " at " + callerAffix : "",
         outputStr
      );
   }

   private String getSubTypeStr(String outputStrRaw) {
      if (outputStrRaw.startsWith("^")) {
         int indexOfClose = outputStrRaw.indexOf(36);
         if (indexOfClose > 1) {
            return outputStrRaw.substring(1, indexOfClose);
         }
      }

      return null;
   }

   private static String getDebugTypeString(DebugType debugType, String subTypeStr) {
      String debugTypeStr = (String)PZOptional.ifPresent(debugType, DebugType.General.toString(), Enum::toString);
      return subTypeStr != null ? debugTypeStr + "." + subTypeStr : debugTypeStr;
   }

   private static String generateCurrentTimeMillisStr() {
      return String.valueOf(System.currentTimeMillis());
   }

   private static String generateCurrentServerTimeMillisStr() {
      return NumberFormat.getNumberInstance().format(TimeUnit.NANOSECONDS.toMillis(GameTime.getServerTime()));
   }

   public void echoToLogFiles(DebugType debugType, LogSeverity logSeverity, String callerAffix, String rawOutString) {
      boolean logToLogFiles = debugType == null || debugType.isLogToLogFilesEnabled(logSeverity);
      boolean logToARF = debugType == null || debugType.isLogToARFEnabled(logSeverity);
      String logFileString = this.formatLogStringForLogFile(debugType, logSeverity, callerAffix, rawOutString);
      if (logToLogFiles) {
         this.echoToLogFile(logFileString);
         this.echoToLoki(logSeverity, logFileString);
      }

      if (logToARF) {
         this.echoToRecording(debugType, logSeverity, callerAffix, rawOutString);
      }
   }

   public void echoExceptionLineToLogFiles(DebugType debugType, LogSeverity logSeverity, String messageType, String outString) {
      String logFileString = this.formatLogStringForLogFile(debugType, logSeverity, "", outString);
      this.echoToLogFile(logFileString);
      this.echoExceptionLineToLoki(logSeverity, messageType, logFileString);
      this.echoToRecording(debugType, logSeverity, "", outString);
   }

   private void echoToLoki(LogSeverity logSeverity, String formattedString) {
      if (this.logSet != null) {
         switch (logSeverity) {
            case Trace:
            case Noise:
               this.logSet.verbose(formattedString);
               break;
            case Debug:
               this.logSet.debug(formattedString);
               break;
            case General:
               this.logSet.info(formattedString);
               break;
            case Warning:
               this.logSet.warning(formattedString);
               break;
            case Error:
               if (this.errorStream == null) {
                  this.errorStream = this.loki.stream().l("level", "error").open();
               }

               this.errorStream.log(formattedString);
               break;
            default:
               this.logSet.unknown(formattedString);
         }
      }
   }

   private void echoExceptionLineToLoki(LogSeverity logSeverity, String messageType, String message) {
      if (this.logSet != null) {
         switch (logSeverity) {
            case Trace:
            case Noise:
               this.logSet.verbose(message, Labels.of("type", messageType));
               break;
            case Debug:
               this.logSet.debug(message, Labels.of("type", messageType));
               break;
            case General:
               this.logSet.info(message, Labels.of("type", messageType));
               break;
            case Warning:
               this.logSet.warning(message, Labels.of("type", messageType));
               break;
            case Error:
               this.logSet.fatal().log(message, Labels.of("type", messageType));
               break;
            default:
               this.logSet.unknown(message, Labels.of("type", messageType));
         }
      }
   }

   private void echoToLogFile(String formattedLine) {
      if (this.logFileLogger == null) {
         if (this.initialized) {
            return;
         }

         this.logFileLogger = new ZLogger(this.getDebugLogFileName(), false);
      }

      try {
         this.logFileLogger.writeUnsafe(formattedLine, null, false);
      } catch (Exception e) {
         this.originalErr.println("Exception thrown writing to log file.");
         this.originalErr.println(e);
         e.printStackTrace(this.originalErr);
      }
   }

   private String getDebugLogFileName() {
      String prefix = "DebugLog";
      return GameServer.server ? "DebugLog-server" : "DebugLog";
   }

   private void echoToRecording(DebugType debugType, LogSeverity logSeverity, String callerAffix, String outString) {
      if (this.recordingOut != null) {
         this.recordingOut.println(this.formatLogStringAnimationRecordingFile(debugType, logSeverity, callerAffix, outString));
      }
   }

   public static void log(DebugType type, String str) {
      type.println(str);
   }

   public static void setLogEnabled(DebugType type, boolean bEnabled) {
      if (type.isEnabled() != bEnabled) {
         type.setLogSeverity(bEnabled ? getDefaultLogSeverity() : LogSeverity.Off);
      }
   }

   public static void setLogEnabledFromCommandLine(String token) {
      if (!token.isEmpty()) {
         try {
            char firstChar = token.charAt(0);
            boolean isEnabled = firstChar != '-';
            String typeName = firstChar != '+' && firstChar != '-' ? token : token.substring(1);
            DebugType type = DebugType.valueOf(typeName);
            if (type == DebugType.General && !isEnabled) {
               return;
            }

            type.setLogSeverity(isEnabled ? LogSeverity.General : LogSeverity.Off);
         } catch (IllegalArgumentException var5) {
         }
      }
   }

   public static void log(String str) {
      log(DebugType.General, str);
   }

   @UsedFromLua
   public static ArrayList<DebugType> getDebugTypes() {
      ArrayList<DebugType> debugTypes = new ArrayList<>(Arrays.asList(DebugType.values()));
      debugTypes.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name(), b.name()));
      return debugTypes;
   }

   @UsedFromLua
   public static String getSelectedProfileName() {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      return dbgCfgFile.getSelectedProfile();
   }

   @UsedFromLua
   public static List<String> getProfileNames() {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      List<String> profileNames = new ArrayList<>();

      for (DebugLogProfile profile : dbgCfgFile.getProfiles()) {
         profileNames.add(profile.getName());
      }

      return profileNames;
   }

   @UsedFromLua
   public static List<String> getProfileAliases() {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      List<String> aliases = new ArrayList<>(dbgCfgFile.getAliases());
      aliases.sort(String.CASE_INSENSITIVE_ORDER);
      return aliases;
   }

   @UsedFromLua
   public static LogSeverity getLogSeverityForSelectedProfile(DebugType debugType) {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      String selectedProfile = dbgCfgFile.getSelectedProfile();
      if (selectedProfile.startsWith("$")) {
         LogSeverity logSeverity = null;

         for (DebugLogProfile profile : dbgCfgFile.resolveAliasProfiles(selectedProfile)) {
            LogSeverity logSeverity1 = profile.getLogSeverity(debugType);
            if (logSeverity1 != null) {
               logSeverity = logSeverity1;
            }
         }

         return logSeverity;
      } else {
         DebugLogProfile profile = dbgCfgFile.getProfile(selectedProfile);
         return profile.getLogSeverity(debugType);
      }
   }

   @UsedFromLua
   public static void invokeProfile(String profileOrAlias) {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      dbgCfgFile.setSelectedProfile(profileOrAlias);
      if (!profileOrAlias.startsWith("$")) {
         log("Selected debug profile = '" + profileOrAlias + "'");
         dbgCfgFile.getProfile(profileOrAlias).invoke();
      } else {
         log("Selected debug alias = '" + profileOrAlias + "'");

         for (DebugLogProfile profile : dbgCfgFile.resolveAliasProfiles(profileOrAlias)) {
            profile.invoke();
         }
      }
   }

   @UsedFromLua
   public static void invokeSelectedProfile() {
      invokeProfile(getSelectedProfileName());
   }

   @UsedFromLua
   public static void updateSelectedProfileAll(LogSeverity logSeverity) {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      DebugLogProfile profile = dbgCfgFile.getProfile(dbgCfgFile.getSelectedProfile());
      profile.updateAll(logSeverity);
   }

   @UsedFromLua
   public static void updateSelectedProfile(DebugType debugType, LogSeverity logSeverity) {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      DebugLogProfile profile = dbgCfgFile.getProfile(dbgCfgFile.getSelectedProfile());
      profile.update(debugType, logSeverity);
   }

   @UsedFromLua
   public static void writeConfigFile() throws IOException {
      DebugLogCfgFile dbgCfgFile = getInstance().dbgCfgFile;
      if (getInstance().debugCfgFileWatcherPath == null) {
         getInstance().debugCfgFileWatcherPath = getConfigFilePath();
      }

      dbgCfgFile.write(getInstance().debugCfgFileWatcherPath);
   }

   private static String getConfigFileName() {
      return GameServer.server ? "debuglog-server.cfg" : "debuglog.cfg";
   }

   private static String getConfigFilePath() {
      return ZomboidFileSystem.instance.getCacheDirSub(getConfigFileName());
   }

   public boolean isLogTraceFileLocationEnabled() {
      return this.logTraceFileLocationEnabled;
   }

   public boolean shouldLogIncludeTimeMs() {
      return this.logTimeMsEnabled;
   }

   public boolean shouldLogIncludeServerTime() {
      return GameServer.server || GameClient.client || this.isLogServerTimeMsEnabled();
   }

   public PrintStream getRecordingOut() {
      return this.recordingOut;
   }

   public void setRecordingOut(PrintStream recordingOut) {
      this.recordingOut = recordingOut;
   }

   public DebugLogStream createLogStream(DebugType debugType) {
      return new DebugLogStream(this.originalOut, this.originalOut, this.originalErr, debugType);
   }

   public boolean isLogServerTimeMsEnabled() {
      return this.logServerTimeMsEnabled;
   }

   public void setLogServerTimeMsEnabled(boolean logServerTimeMsEnabled) {
      this.logServerTimeMsEnabled = logServerTimeMsEnabled;
   }

   public void setStdOut(OutputStream out) {
      this.stdOut.setStream(out);
   }

   public void setStdErr(OutputStream out) {
      this.stdErr.setStream(out);
   }

   public void init() {
      if (!this.initialized) {
         this.initialized = true;
         this.setStdOut(System.out);
         this.setStdErr(System.err);
         System.setOut(DebugType.General.getLogStream());
         System.setErr(this.GeneralErr);
         this.logFileLogger = LoggerManager.getLogger(this.getDebugLogFileName());
         if (!this.lokiInit) {
            this.lokiInit = true;
            String lokiUrl = System.getProperty("lokiUrl");
            if (lokiUrl != null) {
               System.out.println("Loki logging enabled.");
               String lokiUser = System.getProperty("lokiUser");
               String lokiPass = System.getProperty("lokiPass");
               this.loki = TinyLoki.withUrl(lokiUrl)
                  .withThreadExecutor(2000)
                  .withBasicAuth(lokiUser, lokiPass)
                  .withLabels(
                     Labels.of("instance", GameServer.server ? StatisticManager.getInstanceName() : GameClient.username)
                        .l("service_name", GameServer.server ? "pz.server" : "pz.client")
                  )
                  .open();
               this.logSet = this.loki.streamSet().open();
            } else {
               this.loki = null;
               this.logSet = null;
            }
         }

         DebugType.ClientCommand.setLogSeverity(LogSeverity.General);
         DebugType.General.setLogSeverity(LogSeverity.General);
         DebugType.Lua.setLogSeverity(LogSeverity.General);
         DebugType.Mod.setLogSeverity(LogSeverity.General);
         DebugType.Multiplayer.setLogSeverity(LogSeverity.General);
         DebugType.Network.setLogSeverity(LogSeverity.General);
      }
   }

   @HiddenFromLua
   public void loadDebugConfig(String filepath) {
      try {
         this.dbgCfgFile.setDefault();
         if (filepath == null) {
            filepath = getConfigFilePath();
            File file = new File(filepath);
            if (!file.exists() || !file.isFile()) {
               return;
            }
         }

         log("Attempting to read debug config...");
         File file = new File(filepath);
         if (!file.exists() || !file.isFile()) {
            log("Attempting relative path...");
            File p = new File("");
            Path path = Path.of(p.toURI()).getParent();
            file = new File(path + File.separator + filepath);
         }

         DebugType.DetailedInfo.println("file = " + file.getAbsolutePath());
         if (!file.exists() || !file.isFile()) {
            log("Could not find debug config.");
            return;
         }

         try {
            this.dbgCfgFile.read(filepath);
         } catch (Exception e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }

         String selectedProfile = this.dbgCfgFile.getSelectedProfile();
         if (selectedProfile != null) {
            invokeProfile(selectedProfile);
         }

         this.startWatchingDebugCfgFile(file);
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }
   }

   private void startWatchingDebugCfgFile(File file) {
      if (this.debugCfgFileWatcher == null || !this.debugCfgFileWatcherPath.equalsIgnoreCase(file.getPath())) {
         if (this.debugCfgFileWatcher != null) {
            this.stopWatchingDebugCfgFile();
         }

         String cfgFileDir = file.getParent();
         DebugFileWatcher.instance.addDirectory(cfgFileDir);
         this.debugCfgFileWatcherPath = file.getPath();
         this.debugCfgFileWatcher = new PredicatedFileWatcher(this.debugCfgFileWatcherPath, this::isDebugCfgPath, this::onDebugCfgFileChanged);
         DebugFileWatcher.instance.add(this.debugCfgFileWatcher);
      }
   }

   private void stopWatchingDebugCfgFile() {
      DebugFileWatcher.instance.remove(this.debugCfgFileWatcher);
      this.debugCfgFileWatcher = null;
      this.debugCfgFileWatcherPath = null;
   }

   private void onDebugCfgFileChanged(String path) {
      this.loadDebugConfig(this.debugCfgFileWatcherPath);
      printLogLevels();
   }

   private boolean isDebugCfgPath(String path) {
      return StringUtils.equalsIgnoreCase(this.debugCfgFileWatcherPath, path);
   }

   public void readConfigCommand(String s, boolean enable) {
      try {
         String logTypeStr = s;
         String logSeverityStr = null;
         if (StringUtils.containsWhitespace(s)) {
            String[] split = s.split("\\s+");
            logTypeStr = split[0].trim();
            logSeverityStr = split[1].trim();
         }

         LogSeverity logSeverity = LogSeverity.Debug;
         if (!StringUtils.isNullOrWhitespace(logSeverityStr)) {
            logSeverity = LogSeverity.valueOf(logSeverityStr);
         }

         if (logTypeStr.equalsIgnoreCase("LogTraceFileLocation")) {
            this.logTraceFileLocationEnabled = enable;
            return;
         }

         if (logTypeStr.equalsIgnoreCase("LogTimeMsEnabled")) {
            this.logTimeMsEnabled = enable;
            return;
         }

         if (logTypeStr.equalsIgnoreCase("LogServerTimeMsEnabled")) {
            this.logServerTimeMsEnabled = enable;
            return;
         }

         if (logTypeStr.equalsIgnoreCase("all")) {
            for (DebugType type : DebugType.values()) {
               if (type != DebugType.General || enable) {
                  type.setLogSeverity(logSeverity);
                  setLogEnabled(type, enable);
               }
            }

            return;
         }

         DebugType type;
         if (logTypeStr.contains(".")) {
            String[] split = logTypeStr.split("\\.");
            String debugTypeStr = split[0];
            String subTypeStr = split[1];
            type = (DebugType)StringUtils.tryParseEnum(DebugType.class, debugTypeStr, DebugType.General);
            IDebugTypeCategory<?> subCategory = type.getSubCategory();
            if (subCategory == null) {
               throw new IllegalArgumentException("Invalid log type: " + logTypeStr + ". DebugType." + debugTypeStr + " does not have any subTypes.");
            }

            if ("all".equals(subTypeStr)) {
               subCategory.setLogsEnabled(var1x -> enable);
            } else {
               subCategory.setLogEnabled(IDebugTypeCategory::valueOf, subTypeStr, enable);
            }
         } else {
            type = DebugType.valueOf(logTypeStr);
         }

         type.setLogSeverity(logSeverity);
         setLogEnabled(type, enable);
      } catch (Exception e) {
         DebugType.General.printException(e, "Exception thrown in readConfigCommand", LogSeverity.Error);
      }
   }

   public static void nativeLog(String logType, String logSeverity, String logTxt) {
      DebugType type = (DebugType)StringUtils.tryParseEnum(DebugType.class, logType, DebugType.General);
      LogSeverity severity = (LogSeverity)StringUtils.tryParseEnum(LogSeverity.class, logSeverity, LogSeverity.General);
      type.routedWrite(1, severity, logTxt);
   }

   private static final class OutputStreamWrapper extends FilterOutputStream {
      public OutputStreamWrapper(OutputStream out) {
         super(out);
      }

      @Override
      public void write(byte[] b, int off, int len) throws IOException {
         this.out.write(b, off, len);
         if (Core.debug && UIDebugConsole.instance != null && DebugOptions.instance.uiDebugConsoleDebugLog.getValue()) {
            UIDebugConsole.instance.addOutput(b, off, len);
         }
      }

      public void setStream(OutputStream out) {
         this.out = out;
      }
   }

   /** pzopt: B456, the line joined without String.format. */
   public String pzoptBr456_formatLogStringForConsole(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String raw = String.valueOf(output);
      String sub = this.getSubTypeStr(raw);
      StringBuilder b = new StringBuilder(raw.length() + 64);
      b.append(logSeverity.logPrefix).append(StringUtils.leftJustify(getDebugTypeString(debugType, sub), 12)).append(" f:").append(IsoWorld.instance.getFrameNo());
      if (this.shouldLogIncludeTimeMs()) {
         b.append(" t:").append(generateCurrentTimeMillisStr());
      }
      if (this.shouldLogIncludeServerTime()) {
         b.append(" st:").append(generateCurrentServerTimeMillisStr());
      }
      if (!StringUtils.isNullOrEmpty(callerAffix)) {
         b.append(" at ").append(callerAffix);
      }
      return b.append("> ").append(raw, sub != null ? sub.length() + 2 : 0, raw.length()).toString();
   }

   /** pzopt: B456, the line joined without String.format. */
   public String pzoptBr456_formatLogStringForLogFile(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String raw = String.valueOf(output);
      String sub = this.getSubTypeStr(raw);
      StringBuilder b = new StringBuilder(raw.length() + 64);
      b.append(logSeverity.logPrefix).append(StringUtils.leftJustify(getDebugTypeString(debugType, sub), 12)).append(" f:").append(IsoWorld.instance.getFrameNo());
      if (this.shouldLogIncludeTimeMs()) {
         b.append(" t:").append(generateCurrentTimeMillisStr());
      }
      if (this.shouldLogIncludeServerTime()) {
         b.append(" st:").append(generateCurrentServerTimeMillisStr());
      }
      if (!StringUtils.isNullOrEmpty(callerAffix)) {
         b.append(" at ").append(callerAffix);
      }
      return b.append("> ").append(raw, sub != null ? sub.length() + 2 : 0, raw.length()).toString();
   }

   /** pzopt: B456, check mode: our line is the game's, made just before or just after it (frame number and clock move). */
   public String pzoptBr456c_formatLogStringForConsole(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String text = String.valueOf(output);
      String before = this.pzoptStock_formatLogStringForConsole(debugType, logSeverity, callerAffix, text);
      String ours = this.pzoptBr456_formatLogStringForConsole(debugType, logSeverity, callerAffix, text);
      String after = before.equals(ours) ? before : this.pzoptStock_formatLogStringForConsole(debugType, logSeverity, callerAffix, text);
      pzopt.Br.check(456, true, after.equals(ours));
      return before;
   }

   private String pzoptStock_formatLogStringForConsole(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      throw new IllegalStateException();
   }

   /** pzopt: B456, check mode: our line is the game's, made just before or just after it (frame number and clock move). */
   public String pzoptBr456c_formatLogStringForLogFile(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      String text = String.valueOf(output);
      String before = this.pzoptStock_formatLogStringForLogFile(debugType, logSeverity, callerAffix, text);
      String ours = this.pzoptBr456_formatLogStringForLogFile(debugType, logSeverity, callerAffix, text);
      String after = before.equals(ours) ? before : this.pzoptStock_formatLogStringForLogFile(debugType, logSeverity, callerAffix, text);
      pzopt.Br.check(456, true, after.equals(ours));
      return before;
   }

   private String pzoptStock_formatLogStringForLogFile(DebugType debugType, LogSeverity logSeverity, String callerAffix, Object output) {
      throw new IllegalStateException();
   }

}
