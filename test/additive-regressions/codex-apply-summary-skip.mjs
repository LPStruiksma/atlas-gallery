import assert from 'node:assert/strict';
import test from 'node:test';
import { mkdtempSync, rmSync, writeFileSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const runner = fileURLToPath(new URL('../../scripts/ci/codex-apply-runner.mjs', import.meta.url));
const repository = 'LPStruiksma/atlas-gallery';
const prNumber = 1266;
const commentId = 7335282239;
const login = 'chatgpt-codex-connector[bot]';
const sha = '17e7b05bae7eac12e1be7447fd70b84171406ce3';
const marker = '<!-- codex-pull-request-review-summary -->';
const emptyState = {commit_sha:null,has_any_findings:null,has_unresolved_findings:null,status:null};
function summary(status='completed', reviewedSha=sha) {
  const state = {code_review:{commit_sha:reviewedSha,has_any_findings:status==='completed'?false:null,
    has_unresolved_findings:status==='completed'?false:null,status},security_review:emptyState};
  return [marker,'<!-- codex-review-state:v1 '+JSON.stringify(state)+' -->','','<details>',
    '<summary><strong>Codex Review Summary</strong>: '+(status==='completed'?'✅ Completed':'👀 Running')+'</summary>','',
    'This comment shows the latest Codex review activity on this pull request.','',
    '| Review | Status | Commit | Review trigger |','| --- | --- | --- | --- |',
    '| 📝 **Code Review** | '+status+' | '+reviewedSha.slice(0,7)+' | Draft marked ready |','',
    '<details> <summary>ℹ️ About Codex in GitHub</summary>','</details>','','</details>'].join('\n');
}
// Exact public connector summary from atlas-gallery#1266, comment 7335282239.
const actual = "<!-- codex-pull-request-review-summary -->\n<!-- codex-review-state:v1 {\"code_review\":{\"commit_sha\":\"17e7b05bae7eac12e1be7447fd70b84171406ce3\",\"has_any_findings\":false,\"has_unresolved_findings\":false,\"status\":\"completed\"},\"security_review\":{\"commit_sha\":null,\"has_any_findings\":null,\"has_unresolved_findings\":null,\"status\":null}} -->\n\n<details>\n<summary><strong>Codex Review Summary</strong>: ✅ Completed</summary>\n\nThis comment shows the latest Codex review activity on this pull request.\n\n| Review | Status | Commit | Review trigger |\n| --- | --- | --- | --- |\n| 📝 **Code Review** | ✅ **Completed** <relative-time datetime=\"2026-12-02T04:49:40.189533Z\">2026-12-02T04:49:40.189533Z</relative-time> | `17e7b05` | Draft marked ready |\n\n\n\n<details> <summary>ℹ️ About Codex in GitHub</summary>\n<br/>\n\n[Your team has set up Codex to review pull requests in this repo](https://chatgpt.com/codex/cloud/settings/general). Reviews are triggered when you\n- Open a pull request for review\n- Mark a draft as ready\n- Comment \"@codex review\" or \"@codex security review\".\n\nCodex reacts with 👀 while any review is running, comments if it has suggestions, and reacts with 👍 once all reviews finish with no findings.\n\n</details>\n\n</details>";
const malformed = 'bad envelope';
const prRefusal = 'PR must be open same-repo draft on chatgpt/codex-* against main';
const identityRefusal = 'comment identity or PR association mismatch';

function run({eventBody=actual,liveBody=eventBody,draft=false,eventOverrides={},liveOverrides={},eventTop={}}={}) {
  const dir = mkdtempSync(join(tmpdir(),'atlas-codex-summary-'));
  try {
    const comment = {id:commentId,user:{login,type:'Bot'},body:liveBody,
      html_url:'https://github.com/'+repository+'/pull/'+prNumber+'#issuecomment-'+commentId,
      issue_url:'https://api.github.com/repos/'+repository+'/issues/'+prNumber};
    const event = {action:'created',repository:{full_name:repository},issue:{number:prNumber,pull_request:{}},
      comment:{...comment,body:eventBody,...eventOverrides},...eventTop};
    const pr = {state:'open',draft,base:{ref:'main'},
      head:{ref:draft?'chatgpt/codex-1266':'ordinary-review',repo:{full_name:repository},sha:'a'.repeat(40)}};
    writeFileSync(join(dir,'event.json'),JSON.stringify(event));
    writeFileSync(join(dir,'calls'),'');
    writeFileSync(join(dir,'gh'),[
      '#!/usr/bin/env node',
      'const fs=require("node:fs"); const args=process.argv.slice(2);',
      'fs.appendFileSync('+JSON.stringify(join(dir,'calls'))+',JSON.stringify(args)+"\\n");',
      'const path=args.find(x=>x.startsWith("repos/"))||"";',
      'if(path.endsWith("/issues/comments/'+commentId+'")) process.stdout.write('+JSON.stringify(JSON.stringify({...comment,...liveOverrides}))+');',
      'else if(path.endsWith("/pulls/'+prNumber+'")) process.stdout.write('+JSON.stringify(JSON.stringify(pr))+');',
      'else if(path.includes("/issues/'+prNumber+'/comments?")) process.stdout.write("[[]]");',
      'else if(args.includes("POST")&&path.endsWith("/issues/'+prNumber+'/comments")) process.stdout.write("{}");',
      'else {process.stderr.write("unexpected gh call: "+args.join(" ")+"\\n");process.exitCode=9;}'
    ].join('\n')+'\n',{mode:0o755});
    writeFileSync(join(dir,'git'),'#!/bin/sh\necho "git must not run" >&2\nexit 9\n',{mode:0o755});
    const result=spawnSync(process.execPath,[runner],{encoding:'utf8',timeout:15000,
      env:{...process.env,PATH:dir+':'+process.env.PATH,GITHUB_REPOSITORY:repository,
        GITHUB_EVENT_PATH:join(dir,'event.json'),GH_TOKEN:'local-mock-not-a-secret'}});
    const calls=readFileSync(join(dir,'calls'),'utf8').trim().split('\n').filter(Boolean).map(JSON.parse);
    const receipts=calls.flatMap(args=>args.filter(a=>a.startsWith('body=Actor: autodev/codex-apply')).map(a=>a.slice(5)));
    assert.doesNotMatch(result.stderr,/git must not run|unexpected gh call/);
    assert.ok(!calls.some(args=>args.some(a=>a.includes('/actions/workflows/'))));
    return {...result,calls,receipts};
  } finally { rmSync(dir,{recursive:true,force:true}); }
}
function skipped(options) {
  const result=run(options);
  assert.equal(result.status,0,result.stderr);
  assert.deepEqual(result.calls,[['api','repos/'+repository+'/issues/comments/'+commentId]]);
  assert.deepEqual(result.receipts,[]);
  assert.match(result.stderr,new RegExp('skipped Codex review summary comment '+commentId+' on PR '+prNumber));
  return result.receipts;
}
function refused(options,reason) {
  const result=run(options);
  assert.equal(result.status,1,result.stderr);
  assert.equal(result.receipts.length,1);
  assert.equal(result.receipts[0],['Actor: autodev/codex-apply','Status: REFUSED','Comment: '+commentId,'Reason: '+reason].join('\n'));
  assert.ok(result.stderr.includes('reason='+reason),result.stderr);
  return result.receipts;
}
test('real review summary skips normal PR, pending review and stale reviewed head',()=>{
  skipped({});
  skipped({eventBody:summary('running')});
  skipped({draft:true,eventBody:summary('completed','b'.repeat(40))});
  skipped({eventBody:summary('running'),liveBody:summary('completed','b'.repeat(40))});
});
test('review marker, malformed state, lookalike or patch material cannot suppress refusals',()=>{
  for(const body of [marker,actual.replace('"code_review":','"other":'),
    actual.replace('"status":"completed"','"status":123'),
    actual.replace('Codex Review Summary','Implementation Summary'),
    actual.replace('<!-- codex-review-state:v1','<!-- codex-review-state:v2'),
    'prefix\n'+actual,actual+'\nParent: '+sha,actual+'\ndiff --git a/a b/a',
    actual+'\nFrom '+sha+' Mon Sep 17 00:00:00 2001',
    actual+'\n\x60\x60\x60diff\n+change\n\x60\x60\x60',
    '\x60\x60\x60diff\n'+actual+'\n\x60\x60\x60']) {
    refused({eventBody:body},prRefusal);
  }
});
test('mixed edits and ordinary changed implementation keep guard ordering',()=>{
  for(const [eventBody,liveBody] of [[actual,malformed],[malformed,actual],[malformed,'edited implementation']]) {
    refused({eventBody,liveBody},prRefusal);
    refused({draft:true,eventBody,liveBody},'event comment changed since delivery');
  }
});
test('untrusted identity and association cannot skip',()=>{
  refused({eventOverrides:{user:{login,type:'User'}}},prRefusal);
  refused({liveOverrides:{user:{login,type:'User'}}},prRefusal);
  refused({eventOverrides:{user:{login:'other[bot]',type:'Bot'}}},'event identity');
  refused({liveOverrides:{user:{login:'other[bot]',type:'Bot'}}},identityRefusal);
  refused({liveOverrides:{id:99}},identityRefusal);
  refused({liveOverrides:{issue_url:'https://api.github.com/repos/'+repository+'/issues/99'}},identityRefusal);
  refused({eventOverrides:{html_url:'https://github.com/'+repository+'/pull/99#issuecomment-'+commentId}},prRefusal);
  refused({eventTop:{repository:{full_name:'foreign/repo'}}},prRefusal);
});
test('stop-window producer replay: review adds zero, actual malformed implementation adds one refusal',()=>{
  const existing=['Actor: autodev/codex-apply\nStatus: APPLIED'];
  const review=skipped({});
  assert.equal([...existing,...review].length,existing.length);
  const real=refused({draft:true,eventBody:malformed},'expected one diff fence');
  assert.equal([...existing,...review,...real].filter(r=>r.includes('\nStatus: REFUSED')).length,1);
});
