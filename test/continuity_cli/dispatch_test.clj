(ns continuity-cli.dispatch-test
  "Tests for the parent CLI dispatcher.

  Covered:
   - --help / --version / nil-args short-circuits and their exit codes
   - plugin-name regex (accept / reject)
   - plugin-on-path resolution against a synthetic PATH
   - unknown-plugin path returns exit 2 and writes to stderr
   - the `install` route invocation (without spawning real bbin —
     `with-redefs` stubs install-one!)"
  (:require
   [clojure.java.io :as io]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [continuity-cli.dispatch :as d]
   [continuity-cli.install :as install])
  (:import
   (java.nio.file Files)
   (java.nio.file.attribute FileAttribute)))

(defn- with-out-str-and-exit
  "Run `(apply d/main args)` capturing *out*; return {:exit ..., :out ...}."
  [args]
  (let [sw (java.io.StringWriter.)
        exit (binding [*out* sw] (apply d/main args))]
    {:exit exit :out (str sw)}))

(defn- with-err-str
  "Run thunk capturing *err*; return its String contents."
  [thunk]
  (let [sw (java.io.StringWriter.)]
    (binding [*err* sw] (thunk))
    (str sw)))

(deftest help-and-version-short-circuit
  (testing "no args prints help and exits 0"
    (let [{:keys [exit out]} (with-out-str-and-exit [])]
      (is (zero? exit))
      (is (str/includes? out "continuity"))
      (is (str/includes? out "install"))))

  (testing "--help prints help and exits 0"
    (let [{:keys [exit out]} (with-out-str-and-exit ["--help"])]
      (is (zero? exit))
      (is (str/includes? out "install"))))

  (testing "-h is an alias for --help"
    (let [{:keys [exit out]} (with-out-str-and-exit ["-h"])]
      (is (zero? exit))
      (is (str/includes? out "install"))))

  (testing "--version prints a version string and exits 0"
    (let [{:keys [exit out]} (with-out-str-and-exit ["--version"])]
      (is (zero? exit))
      (is (re-find #"continuity \d+\.\d+\.\d+" out))))

  (testing "-V is an alias for --version"
    (let [{:keys [exit out]} (with-out-str-and-exit ["-V"])]
      (is (zero? exit))
      (is (re-find #"continuity \d+\.\d+\.\d+" out)))))

(deftest plugin-name-regex
  (testing "accepts well-formed names"
    (doseq [n ["witness" "auth" "foo-bar" "a" "abc123" "abc_def"]]
      (is (re-matches @#'d/plugin-name-re n) (str "should accept: " n))))

  (testing "rejects names with traversal or shell chars"
    (doseq [n ["../etc" "" "foo bar" ".hidden" "foo/bar" "foo.bar"
               "foo;rm" "-flag" "foo|bar"]]
      (is (not (re-matches @#'d/plugin-name-re n))
          (str "should reject: " (pr-str n))))))

(defn- mkdtemp! ^java.io.File [prefix]
  (let [path (Files/createTempDirectory prefix (into-array FileAttribute []))]
    (.toFile path)))

(defn- write-exec! [^java.io.File dir nm body]
  (let [f (io/file dir nm)]
    (spit f body)
    (.setExecutable f true false)
    f))

(deftest plugin-on-path-search
  (let [d1 (mkdtemp! "cli-d1-")
        d2 (mkdtemp! "cli-d2-")
        sep ":"]
    (try
      (write-exec! d2 "continuity-fake" "#!/bin/sh\nexit 0\n")
      (testing "finds an executable named continuity-<plugin> in PATH"
        (let [path-str (str (.getAbsolutePath d1) sep (.getAbsolutePath d2))
              found (@#'d/plugin-on-path "fake" path-str sep)]
          (is (= (.getAbsolutePath (io/file d2 "continuity-fake")) found))))

      (testing "returns nil if the plugin name fails the regex"
        (let [path-str (str (.getAbsolutePath d2))]
          (is (nil? (@#'d/plugin-on-path "../fake" path-str sep)))
          (is (nil? (@#'d/plugin-on-path "" path-str sep)))))

      (testing "returns nil if no matching executable exists"
        (let [path-str (str (.getAbsolutePath d1))]
          (is (nil? (@#'d/plugin-on-path "fake" path-str sep)))))

      (testing "ignores non-executable files with the right name"
        (let [d3 (mkdtemp! "cli-d3-")
              f  (io/file d3 "continuity-noexec")]
          (try
            (spit f "not executable")
            ;; do NOT set executable
            (let [path-str (.getAbsolutePath d3)]
              (is (nil? (@#'d/plugin-on-path "noexec" path-str sep))))
            (finally
              (.delete f)
              (.delete d3)))))

      (finally
        (doseq [d [d1 d2]]
          (doseq [f (.listFiles d)] (.delete f))
          (.delete d))))))

(deftest unknown-plugin-exits-2
  (testing "an unknown a0 with nothing matching on PATH exits 2 with stderr error"
    (let [stderr (with-err-str
                   (fn []
                     (let [{:keys [exit]}
                           (with-out-str-and-exit
                            ["definitely-not-a-real-continuity-plugin-xyzzy" "subarg"])]
                       (is (= 2 exit)))))]
      (is (str/includes? stderr "unknown plugin")))))

(deftest install-route-dispatches-to-install-ns
  (testing "the `install` token routes into continuity-cli.install/run-install"
    (let [called (atom nil)]
      (with-redefs [install/run-install (fn [args] (reset! called args) 0)]
        (let [{:keys [exit]} (with-out-str-and-exit ["install" "--include" "witness"])]
          (is (zero? exit))
          (is (= ["--include" "witness"] @called)))))))
