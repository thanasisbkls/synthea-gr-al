"""The run wrapper puts property options before the first -d and loads both module folders.
Run: python3 -m unittest discover scripts/tests
"""
import os
import subprocess
import unittest

SCRIPT = os.path.join(os.path.dirname(__file__), "..", "run_country.sh")
ROOT = os.path.join(os.path.dirname(__file__), "..", "..")


def command(*args):
    env = dict(os.environ, DRY_RUN="1")
    done = subprocess.run([SCRIPT, *args], capture_output=True, text=True, env=env, check=True)
    return done.stdout.split()


class RunCountryTest(unittest.TestCase):
    def test_property_options_come_before_the_first_module_folder(self):
        cmd = command("al", "-s", "7", "--lifecycle.death_by_natural_causes=false",
                      "-c", "extra.properties", "-p", "5", "Vlorë")
        first_d = cmd.index("-d")
        for option in ("--lifecycle.death_by_natural_causes=false", "extra.properties"):
            self.assertLess(cmd.index(option), first_d)
        for option in ("-s", "-p", "Vlorë"):
            self.assertGreater(cmd.index(option), first_d)

    def test_both_property_files_and_both_module_folders_are_loaded(self):
        for cc in ("gr", "al"):
            cmd = command(cc, "-p", "1", "X")
            self.assertEqual(["config/common/synthea.properties", f"config/{cc}/synthea.properties"],
                             [cmd[i + 1] for i, a in enumerate(cmd) if a == "-c"])
            self.assertEqual(["config/common/modules", f"config/{cc}/modules"],
                             [cmd[i + 1] for i, a in enumerate(cmd) if a == "-d"])
            self.assertTrue(os.path.isdir(os.path.join(ROOT, "config", cc, "modules")))

    def test_an_unknown_country_fails(self):
        done = subprocess.run([SCRIPT, "us"], capture_output=True, text=True)
        self.assertEqual(2, done.returncode)


if __name__ == "__main__":
    unittest.main()
