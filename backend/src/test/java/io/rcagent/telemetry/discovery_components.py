"""Opt-in real Redis/ClickHouse checks: python <this-file> (Docker required).
Uses isolated, memory-limited containers without host ports or persistent volumes.
"""
import json
from pathlib import Path
import re
import subprocess
import time
import unittest
import uuid

ROOT = Path(__file__).resolve().parents[7]
SOURCE = ROOT / "backend/src/main/java/io/rcagent/telemetry"


def run(*args, stdin=None):
    return subprocess.run(args, input=stdin, text=True, capture_output=True, check=True).stdout.strip()


class Components(unittest.TestCase):
    def test_real_redis_bucket(self):
        name = "rcagent-ticket01-" + uuid.uuid4().hex[:10]
        script = (SOURCE / "RedisIngestionLimits.java").read_text(encoding="utf-8").split('"""')[1]
        run("docker", "run", "-d", "--name", name, "--network", "none", "--memory", "64m",
            "--tmpfs", "/data", "redis:7.4-alpine", "redis-server", "--save", "", "--appendonly", "no")
        try:
            def cli(*args):
                return run("docker", "exec", name, "redis-cli", "--raw", *map(str, args))

            for _ in range(30):
                try:
                    if cli("PING") == "PONG":
                        break
                except subprocess.CalledProcessError:
                    pass
                time.sleep(.1)
            key = "rcagent:ingestion:tb:logs"
            def admit(capacity=3, rate=.5):
                return int(cli("EVAL", script, 1, key, capacity, rate))

            burst = "local function admit()\n" + script + "\nend\nreturn {admit(),admit(),admit(),admit()}"
            self.assertEqual(cli("EVAL", burst, 1, key, 3, .5).splitlines(), ["0", "0", "0", "2"])
            self.assertGreater(int(cli("PTTL", key)), 14000)  # 6s refill + 10s margin
            future = int(cli("HGET", key, "last")) + 10000
            cli("HSET", key, "tokens", .25, "last", future)
            self.assertEqual(admit(), 2)  # ceil(.75/.5), not the window length
            server_seconds = int(cli("TIME").splitlines()[0])
            cli("HSET", key, "tokens", 0, "last", server_seconds * 1000 - 2200)
            self.assertEqual(admit(), 0)  # server-time refill
            future = int(cli("HGET", key, "last")) + 5000
            cli("HSET", key, "tokens", 0, "last", future)
            self.assertEqual(admit(), 2)
            self.assertEqual(int(cli("HGET", key, "last")), future)  # no rollback write
            self.assertEqual(float(cli("HGET", key, "tokens")), 0)
            cli("DEL", key)
            self.assertEqual(admit(1, 10), 0)
            ttl = int(cli("PTTL", key))
            self.assertGreater(ttl, 9000)
            time.sleep(ttl / 1000 + .1)
            self.assertEqual(cli("EXISTS", key), "0")
            self.assertEqual(admit(1, 10), 0)  # expiry occurs only after a full refill
            cli("DEL", key)
            admit(100, .1)
            self.assertGreater(int(cli("PTTL", key)), 1008000)  # dynamic, not fixed 60s
        finally:
            run("docker", "rm", "-f", "-v", name)

    def test_real_clickhouse_catalog_sql(self):
        source = (SOURCE / "ObservationDiscovery.java").read_text(encoding="utf-8")
        window = " WHERE timestampMillis>={start:Int64} AND timestampMillis<{end:Int64}"
        statements = re.findall(r'String sql = (.*?);', source, re.S)
        queries = []
        for statement in statements:
            parts = re.findall(r'"([^"\\]*(?:\\.[^"\\]*)*)"|\b(window)\b', statement)
            queries.append("".join(window if variable else text for text, variable in parts))
        setup = """
            CREATE TABLE logs (service String,timestampMillis Int64) ENGINE=Memory;
            CREATE TABLE spans (service String,startNanos Int64) ENGINE=Memory;
            CREATE TABLE metrics (service String,timestampMillis Int64,name String,kind String,unit String,labelsJson String) ENGINE=Memory;
            INSERT INTO logs VALUES ('logs-only',1000),('api',1000),('outside',2000);
            INSERT INTO spans VALUES ('spans-only',1000000000),('outside-span',2000000000);
            INSERT INTO metrics VALUES ('api',1000,'cpu','GAUGE','%', '{}'),
                ('api',1001,'cpu','GAUGE','%', '{"host":"a"}'),
                ('api',1002,'cpu','GAUGE','%', '{"host":"b","zone":"z"}'),
                ('api',1000,'empty','COUNTER','1', '{}');
            INSERT INTO metrics SELECT 'api',1000,'many-labels','GAUGE','1',
                concat('{"key',toString(number),'":"value"}') FROM numbers(40);
        """
        output = run("docker", "run", "--rm", "-i", "--network", "none", "--memory", "384m",
                     "--entrypoint", "clickhouse", "clickhouse/clickhouse-server:25.3.3.42", "local",
                     "--max_threads=1", "--multiquery", "--param_start=1000", "--param_end=2000", "--param_service=api",
                     stdin=setup + ";\n".join(queries) + ";")
        rows = [json.loads(line) for line in output.splitlines()]
        self.assertEqual([row["service"] for row in rows[:3]], ["api", "logs-only", "spans-only"])
        self.assertEqual(rows[3]["labelKeys"], ["host", "zone"])
        self.assertEqual(rows[4]["labelKeys"], [])
        self.assertEqual(rows[4]["kind"], "COUNTER")
        self.assertEqual(len(rows[5]["labelKeys"]), 33)  # bounded key union across samples


if __name__ == "__main__":
    unittest.main(verbosity=2)
