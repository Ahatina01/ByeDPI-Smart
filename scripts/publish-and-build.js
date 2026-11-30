#!/usr/bin/env node
/**
 * ByeDPI Smart - one-command publisher and CI runner (Node.js built-ins only).
 *
 * What it does on YOUR machine (no sandbox needed, only git + node):
 *   1. Creates (or reuses) a PRIVATE GitHub repository via REST API.
 *   2. git init/add/commit/push of this project (token via remote URL).
 *   3. The push triggers the "Build APK" workflow automatically.
 *   4. Waits for the run, then downloads all APK artifacts to artifacts/.
 *
 * Usage:
 *   set GITHUB_TOKEN=<classic PAT with scope repo>   (Windows cmd)
 *   node scripts/publish-and-build.js [repoName]
 *
 * PowerShell: $env:GITHUB_TOKEN = "<token>"
 *
 * The token is read from the environment only, never printed or sent
 * anywhere except api.github.com and your git remote (x-access-token).
 */

const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const API = 'https://api.github.com';
const REPO_NAME = process.argv[2] || 'byedpi-smart';
const PROJECT_ROOT = path.resolve(__dirname, '..');
const ARTIFACTS_DIR = path.join(PROJECT_ROOT, 'artifacts');
const POLL_INTERVAL_MS = 20_000;
const MAX_WAIT_MINUTES = 45;

const token = process.env.GITHUB_TOKEN;
if (!token) {
  console.error('Set GITHUB_TOKEN first (classic PAT with scope repo).');
  process.exit(1);
}
const headers = {
  Authorization: `Bearer ${token}`,
  Accept: 'application/vnd.github+json',
};

function log(...args) { console.log(new Date().toISOString().slice(11, 19), ...args); }

async function gh(method, urlPath, body) {
  const res = await fetch(API + urlPath, {
    method,
    headers: { ...headers, 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let data;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  return { status: res.status, data };
}

function mustOk(result, allowed = [200, 201]) {
  if (!allowed.includes(result.status)) {
    throw new Error(`GitHub API ${result.status}: ${JSON.stringify(result.data).slice(0, 400)}`);
  }
  return result.data;
}

function git(args, options = {}) {
  return execFileSync('git', args, {
    cwd: PROJECT_ROOT,
    stdio: ['ignore', 'pipe', 'pipe'],
    ...options,
  }).toString().trim();
}

async function main() {
  log('Project root:', PROJECT_ROOT);

  // ---- 1. owner + repo ---------------------------------------------------
  const me = mustOk(await gh('GET', '/user'));
  const owner = process.env.GITHUB_OWNER || me.login;
  log('Owner:', owner);

  const created = await gh('POST', '/user/repos', {
    name: REPO_NAME,
    private: true,
    description: 'ByeDPI Smart - automatic ByeDPI configuration optimizer for Android',
  });
  if (created.status === 201) {
    log('Private repository created.');
  } else if (created.status === 422) {
    log('Repository already exists, reusing.');
  } else {
    throw new Error('Repo creation failed: ' + JSON.stringify(created.data).slice(0, 400));
  }

  // ---- 2. git push -------------------------------------------------------
  const remoteUrl = `https://x-access-token:${token}@github.com/${owner}/${REPO_NAME}.git`;
  if (!fs.existsSync(path.join(PROJECT_ROOT, '.git'))) {
    git(['init']);
  }
  try { git(['remote', 'remove', 'origin']); } catch { /* no origin yet */ }
  git(['remote', 'add', 'origin', remoteUrl]);
  git(['add', '-A']);
  const status = git(['status', '--porcelain']);
  if (status) {
    git(['commit', '-m', 'ByeDPI Smart v1.0.0 - initial import (agent)']);
  } else {
    log('Nothing to commit.');
  }
  git(['branch', '-M', 'main']);
  log('Pushing to origin/main ...');
  git(['push', '-u', 'origin', 'main']);

  // ---- 3. wait for CI ----------------------------------------------------
  log('Waiting for the Build APK workflow ...');
  const deadline = Date.now() + MAX_WAIT_MINUTES * 60_000;
  let run = null;
  while (Date.now() < deadline) {
    const runs = mustOk(await gh('GET', `/repos/${owner}/${REPO_NAME}/actions/runs?per_page=1`));
    const list = runs.workflow_runs || [];
    if (list.length > 0) {
      run = list[0];
      if (run.status === 'completed') {
        log(`Run ${run.id} completed: ${run.conclusion}`);
        break;
      }
      log(`  run ${run.id}: ${run.status} ...`);
    } else {
      log('  no runs yet ...');
    }
    await new Promise(r => setTimeout(r, POLL_INTERVAL_MS));
  }
  if (!run) {
    console.error('No CI run detected within the timeout.');
    process.exit(1);
  }
  if (run.conclusion !== 'success') {
    console.error(`CI finished with conclusion: ${run.conclusion}. Check the Actions tab.`);
    process.exit(1);
  }

  // ---- 4. artifacts ------------------------------------------------------
  const arts = mustOk(await gh('GET', `/repos/${owner}/${REPO_NAME}/actions/runs/${run.id}/artifacts`));
  const artifacts = arts.artifacts || [];
  if (artifacts.length === 0) {
    console.error('Run succeeded but produced no artifacts.');
    process.exit(1);
  }
  fs.mkdirSync(ARTIFACTS_DIR, { recursive: true });
  for (const artifact of artifacts) {
    const target = path.join(ARTIFACTS_DIR, artifact.name + '.zip');
    log('Downloading', artifact.name, '->', target);
    const res = await fetch(`${API}/repos/${owner}/${REPO_NAME}/actions/artifacts/${artifact.id}/zip`, {
      headers,
      redirect: 'follow',
    });
    if (!res.ok) throw new Error(`Artifact download failed: HTTP ${res.status}`);
    const buf = Buffer.from(await res.arrayBuffer());
    fs.writeFileSync(target, buf);
  }

  log('DONE. APK artifacts are in: ' + ARTIFACTS_DIR);
  log('  apk-debug-universal.zip  -> universal debug APK, ready to install');
  log('  apk-release-universal-unsigned.zip -> release, sign with apksigner');
  log('  gradle-wrapper-jar.zip -> gradle-wrapper.jar for local builds');
}

main().catch(err => {
  console.error('FAILED:', err.message);
  process.exit(1);
});
