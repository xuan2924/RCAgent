"""Compose parsing only: no daemon access, images, services or actual credentials."""
import json
import os
from pathlib import Path
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]


class DeploymentContractTest(unittest.TestCase):
    def render(self, workspace=False, gid=None):
        env = os.environ.copy()
        # Do not let inherited real secrets override the placeholder-only env file.
        for line in (ROOT / '.env.example').read_text(encoding='utf-8').splitlines():
            if line and not line.startswith('#') and '=' in line:
                env.pop(line.split('=', 1)[0], None)
        env.pop('WORKSPACE_DOCKER_GID', None)
        env.pop('COMPOSE_FILE', None)
        env.pop('COMPOSE_PROFILES', None)
        if gid is not None:
            env['WORKSPACE_DOCKER_GID'] = gid
        command = ['docker', 'compose', '--env-file', '.env.example', '-f', 'compose.yml']
        if workspace:
            command += ['-f', 'compose.workspace.yml', '--profile', 'workspace-build']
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
        self.assertEqual(backend['environment']['INGESTION_LIMIT_REQUESTS'], '120')

    def test_core_never_requires_socket_group(self):
        result = self.render()
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        backend = json.loads(result.stdout)['services']['backend']
        self.assertNotIn('group_add', backend)
        self.assertFalse(any(v.get('target') == '/var/run/docker.sock' for v in backend.get('volumes', [])))

    def test_workspace_requires_explicit_gid(self):
        self.assertNotEqual(self.render(workspace=True).returncode, 0)

    def test_only_trusted_backend_gets_socket_group(self):
        result = self.render(workspace=True, gid='4242')  # Synthetic group, not a live host permission claim.
        self.assertEqual(result.returncode, 0, 'Compose parsing failed; raw config suppressed')
        services = json.loads(result.stdout)['services']
        self.assertEqual(services['backend']['group_add'], ['4242'])
        for name, service in services.items():
            if name != 'backend':
                self.assertNotIn('group_add', service)
                self.assertFalse(any(v.get('target') == '/var/run/docker.sock' for v in service.get('volumes', [])))
        self.assertIn('USER 10001:10001', (ROOT / 'backend/Dockerfile').read_text(encoding='utf-8'))
        self.assertEqual(services['workspace-image']['profiles'], ['workspace-build'])
        self.assertEqual(services['workspace-proxy-image']['profiles'], ['workspace-build'])


if __name__ == '__main__':
    unittest.main()
