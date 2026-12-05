"""Compose parsing only: no daemon access, images, services or actual credentials."""
import json
import os
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]


class DeploymentContractTest(unittest.TestCase):
    def render(self):
        env = os.environ.copy()
        # Do not let inherited real secrets override the placeholder-only env file.
        for line in (ROOT / '.env.example').read_text(encoding='utf-8').splitlines():
            if line and not line.startswith('#') and '=' in line:
                env.pop(line.split('=', 1)[0], None)
        env.pop('COMPOSE_FILE', None)
        env.pop('COMPOSE_PROFILES', None)
        command = ['docker', 'compose', '--env-file', '.env.example', '-f', 'compose.yml']
        command += ['--profile', 'observability', '--profile', 'mock', 'config', '--format', 'json']
        return subprocess.run(command, cwd=ROOT, env=env, capture_output=True, text=True, timeout=30)

    def test_kafka_volume_initialized_before_non_root_broker(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        services = json.loads(result.stdout)['services']
        broker, initializer = services['kafka'], services['kafka-volume-init']
        self.assertEqual(broker['user'], '1000:1000')
        self.assertEqual(broker['depends_on']['kafka-volume-init']['condition'], 'service_completed_successfully')
        self.assertEqual(initializer['user'], '0:0')
        self.assertEqual(initializer['restart'], 'no')
        self.assertEqual(initializer['command'], ['chown 1000:1000 /data'])
        self.assertEqual(initializer['volumes'][0]['source'], broker['volumes'][0]['source'])
        self.assertEqual(broker['volumes'][0]['target'], '/tmp/kraft-combined-logs')

    def test_redis_is_private_ephemeral_authenticated_coordination(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        config = json.loads(result.stdout)
        redis = config['services']['redis']
        self.assertEqual(redis['image'], 'redis:7.4.2-alpine')
        self.assertEqual(redis['user'], 'redis')
        self.assertFalse(redis.get('ports'))
        self.assertEqual(redis['secrets'][0]['source'], 'redis_password')
        self.assertEqual(config['secrets']['redis_password']['environment'], 'REDIS_PASSWORD')
        backend = config['services']['backend']
        self.assertEqual(backend['depends_on']['redis']['condition'], 'service_healthy')
        self.assertEqual(backend['environment']['REDIS_HOST'], 'redis')
        self.assertNotIn('INGESTION_LIMIT_REQUESTS', backend['environment'])

    def test_backend_never_mounts_docker_socket_or_joins_socket_group(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        backend = json.loads(result.stdout)['services']['backend']
        self.assertNotIn('group_add', backend)
        self.assertFalse(any(v.get('target') == '/var/run/docker.sock' for v in backend.get('volumes', [])))

    def test_no_service_mounts_docker_socket(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        services = json.loads(result.stdout)['services']
        for name, service in services.items():
            self.assertNotIn('group_add', service, name)
            self.assertFalse(any('docker.sock' in str(v.get('target', '')) + str(v.get('source', '')) for v in service.get('volumes', [])), name)
        self.assertNotIn('workspace-image', services)
        self.assertIn('USER 10001:10001', (ROOT / 'backend/Dockerfile').read_text(encoding='utf-8'))

    def test_long_running_services_restart_log_and_probe(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        services = json.loads(result.stdout)['services']
        names = ('redis', 'postgres', 'kafka', 'clickhouse', 'backend', 'otel-collector',
                 'prometheus', 'alertmanager', 'mock-source', 'frontend')
        for name in names:
            self.assertEqual(services[name].get('restart'), 'unless-stopped', name)
            self.assertEqual(services[name].get('logging', {}).get('driver'), 'json-file', name)
        self.assertIn('healthcheck', services['backend'])
        kafka_probe = ' '.join(services['kafka']['healthcheck']['test'])
        self.assertIn('KAFKA_HEAP_OPTS', kafka_probe)


if __name__ == '__main__':
    unittest.main()
