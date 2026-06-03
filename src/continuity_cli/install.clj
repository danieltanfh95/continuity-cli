(ns continuity-cli.install
  "The `continuity install --include <names>` subcommand. Wraps `bbin
  install` for a hardcoded set of known plugins.

  Data shapes:

    plugins :: {String, {:repo String, :bin String}}
       canonical map of plugin short-name → install coordinates.

    cli args :: [\"--include\" \"witness,auth\" \"--force\"]
       parsed by `clojure.tools.cli` into {:include #{\"witness\" \"auth\"}
                                           :force   true?}

    bbin invocation :: ProcessBuilder
       [\"bbin\" \"install\" \"https://github.com/<repo>.git\" \"--as\" \"<bin>\"]
       optionally with \"--force\" appended.

    output line :: String
       \"[ok]   continuity-<bin>\"  on success
       \"[fail] continuity-<bin>: exit <n>\"  on failure

    return value :: int (exit code)
       0 if every requested plugin installed cleanly;
       2 on usage error (no --include, unknown plugin name);
       1 if any plugin's `bbin install` returned non-zero."
  (:require
   [clojure.string :as str]
   [clojure.tools.cli :as cli]))

(def plugins
  "Known plugins. The :bin field is the on-disk executable name (also the
  PATH-discovered plugin name with the `continuity-` prefix stripped by the
  dispatcher). The :repo field is `<owner>/<name>` on GitHub."
  {"auth"    {:repo "danieltanfh95/continuity-auth"
              :bin  "continuity-auth"}
   "witness" {:repo "danieltanfh95/continuity-witness"
              :bin  "continuity-witness"}})

(def ^:private cli-options
  [["-i" "--include INCLUDE"
    "Comma-separated list of plugin short-names to install (e.g. witness,auth)"
    :parse-fn (fn [s]
                (->> (str/split s #",")
                     (map str/trim)
                     (remove str/blank?)
                     (into #{})))]
   ["-f" "--force" "Pass --force to `bbin install` (reinstall even if present)"]
   ["-h" "--help"]])

(def ^:private help-text
  (str
   "continuity install — install one or more continuity-* plugins via bbin\n"
   "\n"
   "Usage:\n"
   "  continuity install --include <names>  [--force]\n"
   "\n"
   "Options:\n"
   "  -i, --include INCLUDE  comma-separated plugin short-names\n"
   "  -f, --force            pass --force to `bbin install`\n"
   "  -h, --help             this help\n"
   "\n"
   "Known plugins:\n"
   "  auth      cryptographic device-continuity client\n"
   "  witness   delegation-and-audit primitive\n"
   "\n"
   "Examples:\n"
   "  continuity install --include witness\n"
   "  continuity install --include witness,auth\n"
   "  continuity install --include witness --force\n"))

(defn bbin-on-path?
  "True if a `bbin` executable is on PATH. Public to enable test stubbing."
  []
  (let [path (or (System/getenv "PATH") "")
        sep  (System/getProperty "path.separator")]
    (some (fn [dir]
            (let [f (java.io.File. ^String dir "bbin")]
              (and (.isFile f) (.canExecute f))))
          (remove str/blank? (str/split path (re-pattern (java.util.regex.Pattern/quote sep)))))))

(defn install-one!
  "Shell out to `bbin install <https-git-url> --as <bin> [--force]`.
   Stdio inherited so users see bbin's progress lines directly.
   Returns the bbin process exit code. Public to enable test stubbing."
  [{:keys [repo bin]} force?]
  (let [url  (str "https://github.com/" repo ".git")
        argv (cond-> ["bbin" "install" url "--as" bin]
               force? (conj "--force"))
        pb   (doto (ProcessBuilder. ^java.util.List (vec argv))
               (.inheritIO))]
    (.waitFor (.start pb))))

(defn run-install
  "Entry point invoked by dispatch.clj. Receives the args AFTER the
  `install` token (i.e. `[\"--include\" \"...\"]`). Returns an int exit
  code."
  [args]
  (let [{:keys [options errors summary]}
        (cli/parse-opts args cli-options)]
    (cond
      (:help options)
      (do (println help-text) 0)

      errors
      (do (binding [*out* *err*]
            (doseq [e errors] (println e))
            (println "")
            (println summary))
          2)

      (empty? (:include options))
      (do (binding [*out* *err*]
            (println "continuity install: --include is required")
            (println "")
            (println help-text))
          2)

      :else
      (let [requested (:include options)
            unknown   (remove (set (keys plugins)) requested)]
        (cond
          (seq unknown)
          (do (binding [*out* *err*]
                (println (str "continuity install: unknown plugin name(s): "
                              (str/join ", " (sort unknown))))
                (println (str "Known plugins: " (str/join ", " (sort (keys plugins))))))
              2)

          (not (bbin-on-path?))
          (do (binding [*out* *err*]
                (println "continuity install: `bbin` not found on PATH.")
                (println "Install bbin first: https://github.com/babashka/bbin")
                (println "  brew install babashka/brew/bbin")
                (println "  # or follow the bbin README for manual install"))
              2)

          :else
          (let [force? (boolean (:force options))
                results
                (mapv (fn [name]
                        (let [{:keys [bin] :as spec} (get plugins name)
                              code (install-one! spec force?)]
                          (if (zero? code)
                            (println (str "[ok]   " bin))
                            (binding [*out* *err*]
                              (println (str "[fail] " bin ": exit " code))))
                          code))
                      (sort requested))]
            (if (every? zero? results) 0 1)))))))
