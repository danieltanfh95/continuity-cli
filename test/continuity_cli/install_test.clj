(ns continuity-cli.install-test
  "Tests for the `continuity install` subcommand.

  Covered:
   - --help short-circuit returns 0
   - missing --include returns 2
   - --include with only unknown names returns 2
   - --include CSV is parsed into a set of names
   - --force passthrough to install-one!
   - successful multi-name install returns 0; partial failure returns 1
   - bbin-missing path returns 2 with a helpful stderr message

  The actual `bbin install` call is stubbed via `with-redefs` over the
  private `install-one!` and `bbin-on-path?` vars."
  (:require
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing]]
   [continuity-cli.install :as install]))

(defn- with-err-str [thunk]
  (let [sw (java.io.StringWriter.)]
    (binding [*err* sw] (thunk))
    (str sw)))

(defn- with-out-str-capturing [thunk]
  (let [sw (java.io.StringWriter.)
        result (binding [*out* sw] (thunk))]
    {:result result :out (str sw)}))

(deftest help-short-circuits
  (testing "--help returns 0 and prints usage"
    (let [{:keys [result out]} (with-out-str-capturing
                                #(install/run-install ["--help"]))]
      (is (zero? result))
      (is (str/includes? out "continuity install"))
      (is (str/includes? out "--include")))))

(deftest missing-include-is-usage-error
  (testing "no --include returns 2 with stderr help"
    (let [stderr (with-err-str
                   (fn []
                     (is (= 2 (install/run-install [])))))]
      (is (str/includes? stderr "--include is required")))))

(deftest unknown-plugin-name-is-error
  (testing "an unknown name in --include returns 2"
    (let [stderr (with-err-str
                   (fn []
                     (is (= 2 (install/run-install
                               ["--include" "not-a-real-plugin"])))))]
      (is (str/includes? stderr "unknown plugin"))
      (is (str/includes? stderr "not-a-real-plugin")))))

(deftest mixed-known-and-unknown-rejects
  (testing "if any name is unknown the whole install rejects (no partial run)"
    (let [calls (atom [])]
      (with-redefs [install/install-one! (fn [spec force?]
                                           (swap! calls conj [spec force?])
                                           0)
                    install/bbin-on-path? (constantly true)]
        (let [stderr (with-err-str
                       (fn []
                         (is (= 2 (install/run-install
                                   ["--include" "witness,bogus"])))))]
          (is (empty? @calls) "should not invoke bbin if any name is unknown")
          (is (str/includes? stderr "bogus")))))))

(deftest bbin-missing-is-usage-error
  (testing "if bbin is not on PATH, returns 2 with install hint"
    (let [calls (atom [])]
      (with-redefs [install/install-one! (fn [spec force?]
                                           (swap! calls conj [spec force?])
                                           0)
                    install/bbin-on-path? (constantly false)]
        (let [stderr (with-err-str
                       (fn []
                         (is (= 2 (install/run-install
                                   ["--include" "witness"])))))]
          (is (empty? @calls))
          (is (str/includes? stderr "bbin"))
          (is (str/includes? stderr "PATH")))))))

(deftest single-known-plugin-installs-cleanly
  (testing "--include witness shells out to bbin and returns 0 on success"
    (let [calls (atom [])]
      (with-redefs [install/install-one! (fn [spec force?]
                                           (swap! calls conj [(:bin spec) force?])
                                           0)
                    install/bbin-on-path? (constantly true)]
        (let [{:keys [result out]}
              (with-out-str-capturing
               #(install/run-install ["--include" "witness"]))]
          (is (zero? result))
          (is (= [["continuity-witness" false]] @calls))
          (is (str/includes? out "[ok]   continuity-witness")))))))

(deftest multi-include-installs-all-and-sorts
  (testing "CSV --include installs each in sorted order"
    (let [calls (atom [])]
      (with-redefs [install/install-one! (fn [spec _force?]
                                           (swap! calls conj (:bin spec))
                                           0)
                    install/bbin-on-path? (constantly true)]
        (let [{:keys [result]}
              (with-out-str-capturing
               #(install/run-install ["--include" "witness,auth"]))]
          (is (zero? result))
          (is (= ["continuity-auth" "continuity-witness"] @calls)))))))

(deftest force-flag-is-passed-through
  (testing "--force surfaces as force? = true in install-one!"
    (let [forces (atom [])]
      (with-redefs [install/install-one! (fn [_spec force?]
                                           (swap! forces conj force?)
                                           0)
                    install/bbin-on-path? (constantly true)]
        (with-out-str-capturing
         #(install/run-install ["--include" "witness" "--force"]))
        (is (= [true] @forces))))))

(deftest partial-failure-returns-1
  (testing "if any bbin invocation fails, run-install returns 1"
    (with-redefs [install/install-one! (fn [spec _force?]
                                         (if (= "continuity-auth" (:bin spec))
                                           1
                                           0))
                  install/bbin-on-path? (constantly true)]
      (let [stderr (with-err-str
                     (fn []
                       (let [{:keys [result]}
                             (with-out-str-capturing
                              #(install/run-install
                                ["--include" "witness,auth"]))]
                         (is (= 1 result)))))]
        (is (str/includes? stderr "[fail] continuity-auth"))))))
