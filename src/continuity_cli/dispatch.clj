(ns continuity-cli.dispatch
  "Top-level CLI dispatcher for the `continuity` binary. Routes one of:

      continuity install --include <names>   built-in installer subcommand
      continuity <plugin> [args...]          PATH-based plugin discovery
      continuity --version | --help

  Designed to load under both babashka (the install-ergonomic surface,
  via `bin/continuity`) and the JVM (via `clojure -M -m
  continuity-cli.dispatch ...` for development). Avoid any JVM-only
  require here.

  Plugin discovery mirrors git's external-subcommand convention:
  `continuity foo bar` looks for an executable named `continuity-foo` on
  PATH and runs it with the remaining args, stdio inherited. Plugin names
  must match `[a-zA-Z0-9][a-zA-Z0-9_-]*` to prevent path traversal via
  e.g. `continuity ../bad`. The `install` built-in is checked before
  PATH lookup, so an unrelated `continuity-install` on PATH cannot
  shadow it."
  (:require
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str]))

(defn- read-config-version []
  (try
    (let [r (io/resource "config.edn")]
      (when r
        (-> r slurp edn/read-string :continuity-cli/version)))
    (catch Exception _ nil)))

(def ^:private fallback-version "0.1.0")

(defn- version-string []
  (or (read-config-version) fallback-version))

(def ^:private help-text
  (str
   "continuity — parent dispatcher for the continuity-* plugin family\n"
   "\n"
   "Usage:\n"
   "  continuity install --include <names>   install one or more plugins\n"
   "  continuity <plugin> [args...]          run a continuity-<plugin> binary\n"
   "  continuity --version                   print version\n"
   "  continuity --help                      this help\n"
   "\n"
   "Known plugins (installable via `continuity install --include`):\n"
   "  auth      cryptographic device-continuity client\n"
   "  witness   delegation-and-audit primitive\n"
   "\n"
   "Other plugins: any `continuity-<name>` executable on PATH dispatches\n"
   "automatically. Run `continuity <plugin> --help` for plugin-specific\n"
   "usage.\n"
   "\n"
   "Examples:\n"
   "  continuity install --include witness,auth\n"
   "  continuity witness ping\n"
   "  continuity auth init\n"))

;; --- plugin discovery ----------------------------------------------------

(def ^:private plugin-name-re #"^[a-zA-Z0-9][a-zA-Z0-9_-]*$")

(defn- plugin-on-path
  "Search `path-str` for an executable named `continuity-<plugin>`. Returns
  the absolute path string, or nil. The 1-arity form reads `$PATH` and
  `path.separator` from the JVM; the 3-arity form takes the path string
  and separator explicitly (test seam)."
  ([plugin]
   (plugin-on-path plugin
                   (or (System/getenv "PATH") "")
                   (System/getProperty "path.separator")))
  ([plugin path-str sep]
   (when (re-matches plugin-name-re (or plugin ""))
     (let [bin-name (str "continuity-" plugin)]
       (some (fn [dir]
               (let [f (io/file dir bin-name)]
                 (when (and (.isFile f) (.canExecute f))
                   (.getAbsolutePath f))))
             (remove str/blank? (str/split path-str (re-pattern (java.util.regex.Pattern/quote sep)))))))))

(defn- run-plugin
  "Spawn the external plugin with the given args, inheriting stdio.
  Returns the plugin's exit code."
  [^String plugin-path args]
  (let [pb (doto (ProcessBuilder. ^java.util.List (vec (cons plugin-path args)))
             (.inheritIO))]
    (.waitFor (.start pb))))

;; --- install (lazy require so dispatch.clj has no static dep on tools.cli) -

(defn- run-install [args]
  (try
    (require 'continuity-cli.install)
    (let [run (resolve 'continuity-cli.install/run-install)]
      (if run
        (run args)
        (do (binding [*out* *err*]
              (println "install namespace did not expose `run-install` — internal error"))
            2)))
    (catch Throwable t
      (binding [*out* *err*]
        (println (str "Failed to load install subsystem: " (.getMessage t))))
      2)))

(defn main
  "Entry point. Returns an integer exit code; does NOT call System/exit
  itself (callers — `-main`, tests — make that decision)."
  [& argv]
  (let [args (vec argv)
        a0   (first args)]
    (cond
      (or (= "--help" a0) (= "-h" a0) (nil? a0))
      (do (println help-text) 0)

      (or (= "--version" a0) (= "-V" a0))
      (do (println (str "continuity " (version-string))) 0)

      (= "install" a0)
      (run-install (rest args))

      :else
      (if-let [plugin (plugin-on-path a0)]
        (run-plugin plugin (rest args))
        (do (binding [*out* *err*]
              (println (str "unknown plugin: " a0))
              (println "")
              (println help-text))
            2)))))

(defn -main
  "CLI-side entry resolved by `bb -m continuity-cli.dispatch`. Wraps
  `main` with `System/exit` so non-zero exit codes propagate."
  [& argv]
  (System/exit (apply main argv)))
