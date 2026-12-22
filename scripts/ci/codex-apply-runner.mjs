// Trusted-main GitHub Actions entry point for bounded Codex patch application.
// Never checkout the untrusted PR until its SHA, branch and patch are validated.
import { spawnSync } from 'node:child_process';
import { readFileSync, mkdtempSync, writeFileSync, rmSync, openSync, closeSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { inspectCodexReply, codexPathRefusal, normalizeEvidencePrefixes, verifyEvidenceManifest, evidenceSha256 } from './codex-apply.mjs';

const repository=process.env.GITHUB_REPOSITORY;
const token=process.env.GH_TOKEN;
const eventPath=process.env.GITHUB_EVENT_PATH;
const event=JSON.parse(readFileSync(eventPath,'utf8'));
const prNumber=event.issue?.number;
const commentId=event.comment?.id;
let outcome='REFUSED';
let reason='unverified event';
let appliedSha=null;
let reportedCodexSha=null;
let folder=null;
let reviewOnly=false;

// Capture stderr independently of the stdout buffer limit. This runner only
// handles public repository operations; never print argv, environment or stdout
// (which may contain request payloads). Omit the known workflow credential in
// its literal and Git Basic-auth forms, not non-sensitive diagnostic text.
function withoutCredential(value) {
  let text=String(value);
  if(token) {
    for(const secret of [Buffer.from('x-access-token:'+token).toString('base64'),token])
      text=text.split(secret).join('[credential omitted]');
  }
  return text;
}
function spawnCaptured(command,args,options={}) {
  const dir=mkdtempSync(join(tmpdir(),'atlas-codex-diagnostic-'));
  const path=join(dir,'stderr');
  let fd;
  try {
    fd=openSync(path,'w',0o600);
    const result=spawnSync(command,args,{...options,stdio:['pipe','pipe',fd]});
    return {...result,stderr:readFileSync(path,'utf8')};
  } finally {
    if(fd!==undefined) closeSync(fd);
    rmSync(dir,{recursive:true,force:true});
  }
}
function subprocessFailure(command,operation,result) {
  const stderr=String(result.stderr??'');
  const error=result.error;
  const detail=stderr||error?.message||'no stderr';
  return withoutCredential(command+' '+operation+' failed: '+detail+
    '\nstatus='+String(result.status)+' signal='+String(result.signal)+
    (error?'\nerror.name='+error.name+' error.code='+String(error.code)+' error.message='+error.message:''));
}
function exec(command,args,options={}) {
  const result=spawnCaptured(command,args,{encoding:'utf8',timeout:60000,maxBuffer:1024*1024,
    env:{...process.env,GIT_CONFIG_NOSYSTEM:'1',GIT_CONFIG_GLOBAL:'/dev/null'},...options});
  if(result.error||result.status!==0)
    throw Error(subprocessFailure(command,args[0],result));
  return String(result.stdout||'').trim();
}
// A GitHub comment is a bounded transport, not the diagnostic record. The
// workflow log retains the full reason and IDs even if the receipt POST fails.
function receiptReason(value) {
  const bytes=Buffer.from(value,'utf8');
  if(bytes.length<=60000) return value;
  const runId=process.env.GITHUB_RUN_ID;
  const record=runId&&/^\d+$/.test(runId)
    ? 'https://github.com/'+repository+'/actions/runs/'+runId
    : 'local runner stderr (no Actions run ID)';
  return bytes.subarray(0,60000).toString('utf8')+'\n[bounded copy; full diagnostic: '+record+']';
}
function gh(args){return exec('gh',args);}
function validPr(pr) {
  return pr && pr.state==='open' && pr.draft===true && pr.base?.ref==='main' &&
    pr.head?.repo?.full_name===repository &&
    /^chatgpt\/codex-[a-zA-Z0-9_-]+$/.test(pr.head?.ref||'') &&
    /^[a-f0-9]{40}$/.test(pr.head?.sha||'') && pr.head?.ref!=='main';
}
function refuse(text) { reason=text; throw Error(text); }
function validComment(comment) {
  return comment && comment.id===commentId &&
    comment.user?.login==='chatgpt-codex-connector[bot]' &&
    typeof comment.body==='string' &&
    comment.html_url==='https://github.com/'+repository+'/pull/'+prNumber+'#issuecomment-'+commentId &&
    comment.issue_url==='https://api.github.com/repos/'+repository+'/issues/'+prNumber;
}
// Positive review-only evidence, aligned with autodev #2132's state and patch
// checks. The summary presentation is also required for this producer skip.
function reviewState(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value) &&
    ['commit_sha','has_any_findings','has_unresolved_findings','status'].every(k=>Object.hasOwn(value,k)) &&
    (value.commit_sha===null || (typeof value.commit_sha==='string' && /^[0-9a-f]{40}$/.test(value.commit_sha))) &&
    [value.has_any_findings,value.has_unresolved_findings].every(v=>v===null||typeof v==='boolean') &&
    (value.status===null || (typeof value.status==='string' && value.status.length>0));
}
function isReviewSummary(comment) {
  if(!validComment(comment)||comment.user.type!=='Bot') return false;
  const body=comment.body;
  if(/(?:^|\n)[ \t]*(?:\x60{3,}|~{3,}|Parent:|From [0-9a-f]{7,40}\b|Subject:\s*\[PATCH\b|diff --git\b|@@\s|--- [ab]\/|\+\+\+ [ab]\/|GIT binary patch\b)/im.test(body)) return false;
  const match=body.match(/^<!-- codex-pull-request-review-summary -->\r?\n<!-- codex-review-state:v1 (\{[^\r\n]*\}) -->\r?\n\r?\n<details>\r?\n<summary><strong>Codex Review Summary<\/strong>: [^\r\n]+<\/summary>\r?\n\r?\nThis comment shows the latest Codex review activity on this pull request\.\r?\n/);
  if(!match) return false;
  try {
    const value=JSON.parse(match[1]);
    return reviewState(value?.code_review)&&reviewState(value?.security_review);
  } catch { return false; } // Not positive evidence: retain the ordinary guard path.
}
try {
  if(repository!=='LPStruiksma/atlas-gallery'||!token||event.action!=='created'||
     !event.issue?.pull_request || event.comment?.user?.login!=='chatgpt-codex-connector[bot]' ||
     !Number.isSafeInteger(prNumber)||!Number.isSafeInteger(commentId)) refuse('event identity');
  const comment=JSON.parse(gh(['api','repos/'+repository+'/issues/comments/'+commentId]));
  if(!validComment(comment)) refuse('comment identity or PR association mismatch');
  // A created event and its authenticated live comment can differ after the
  // connector edits a running review. Both must independently be review-only.
  // Never weaken the original guard order or body equality for other replies.
  if(event.repository?.full_name===repository && isReviewSummary(event.comment) && isReviewSummary(comment)) {
    reviewOnly=true;
    process.stderr.write('skipped Codex review summary comment '+commentId+' on PR '+prNumber+
      ': authenticated event and live review-only envelopes; no terminal apply receipt\n');
  } else {
  const pr=JSON.parse(gh(['api','repos/'+repository+'/pulls/'+prNumber]));
  if(!validPr(pr)) refuse('PR must be open same-repo draft on chatgpt/codex-* against main');
  const baseSha=pr.head.sha;
  const prComments=JSON.parse(gh(['api','--paginate','--slurp','repos/'+repository+'/issues/'+prNumber+'/comments?per_page=100'])).flat();
  if(prComments.some(c=>c.id!==commentId && c.user?.login==='github-actions[bot]' &&
      String(c.body||'').startsWith('Actor: autodev/codex-apply'+String.fromCharCode(10)+'Status: APPLIED')))
    refuse('one auto-apply per canary PR');
  // The Codex reply must declare the exact expected head in its mail header.
  if(event.comment.body!==comment.body) refuse('event comment changed since delivery');
  // Path policy comes from trusted main (this runner's own checkout), never the PR.
  const projectPolicy=JSON.parse(readFileSync(new URL('../../.autodev/project.json',import.meta.url),'utf8'));
  const protection=projectPolicy?.authority?.protection;
  // Design-evidence image prefixes (#1931). Absent or empty: every binary hunk is refused.
  const evidencePrefixes=normalizeEvidencePrefixes(projectPolicy?.authority?.codexApply?.evidencePrefixes);
  const result=inspectCodexReply(comment.body,baseSha,{evidencePrefixes});
  if(!result.ok) refuse(result.reason);
  reportedCodexSha=result.reportedCommit||null;
  const denied=[protection?.unconditionalHumanOnlyPaths,protection?.candidateHardWriteDenied];
  if(denied.some(list=>!Array.isArray(list)||!list.length)) refuse('trusted path policy unreadable');
  for(const name of result.paths) {
    const why=codexPathRefusal(name,denied.flat());
    if(why) refuse('path refused ('+why+'): '+name);
  }
  const kinds=new Map(result.files.map(f=>[f.path,f.kind]));
  if(kinds.size!==result.paths.length || result.paths.some(name=>!kinds.has(name))) refuse('patch file kinds mismatch');
  folder=mkdtempSync(join(tmpdir(),'autodev-codex-'));
  const checkout=join(folder,'repo');
  // No candidate code is executed: git am uses disabled hooks and worktree-only
  // patching, with no npm install, scripts, or PR-provided Git configuration.
  exec('git',['-c','http.extraheader=AUTHORIZATION: basic '+Buffer.from('x-access-token:'+token).toString('base64'),
    'clone','--no-tags','https://github.com/'+repository+'.git',checkout]);
  exec('git',['-C',checkout,'-c','http.extraheader=AUTHORIZATION: basic '+Buffer.from('x-access-token:'+token).toString('base64'),
    'fetch','origin',baseSha]);
  exec('git',['-C',checkout,'checkout','--detach',baseSha]);
  const current=JSON.parse(gh(['api','repos/'+repository+'/pulls/'+prNumber]));
  if(!validPr(current)||current.head.sha!==baseSha) refuse('head moved before apply');
  for(const name of result.paths) {
    const existing=spawnCaptured('git',['-C',checkout,'ls-tree','-r',baseSha,'--',name],{encoding:'utf8'});
    if(existing.error||existing.status!==0) refuse('cannot inspect base tree: '+subprocessFailure('git','ls-tree',existing));
    const entry=existing.stdout.trim();
    if(kinds.get(name)==='add' && entry) refuse('added file already exists: '+name);
    if(kinds.get(name)==='modify' &&
       !new RegExp('^100(?:644|755) blob [a-f0-9]{40}\t'+name.replace(/[.*+?^${}()|[\]\\]/g,'\\$&')+'$').test(entry))
      refuse('edited file is not an existing regular file: '+name);
  }
  const patchFile=join(folder,'candidate.patch');
  writeFileSync(patchFile,result.patch+'\n',{mode:0o600});
  const emptyHooks=join(folder,'hooks');
  exec('mkdir',['-p',emptyHooks]);
  exec('git',['-C',checkout,'-c','core.hooksPath='+emptyHooks,
    '-c','user.name=Codex patch relay','-c','user.email=codex-relay@users.noreply.github.com',
    'am','--no-gpg-sign','--no-3way',patchFile]);
  const touched=exec('git',['-C',checkout,'diff-tree','--no-commit-id','--name-only','-r','HEAD']).split('\n').filter(Boolean).sort();
  if(JSON.stringify(touched)!==JSON.stringify([...result.paths].sort())) refuse('applied paths changed');
  const checkFiles=exec('git',['-C',checkout,'diff-tree','--no-commit-id','--name-status','-r','HEAD']).split('\n');
  if(checkFiles.some(x=>{const [status,name]=x.split('\t');
      return status!==(kinds.get(name)==='add'?'A':'M');})) refuse('unexpected commit operation');
  const modes=exec('git',['-C',checkout,'diff-tree','--no-commit-id','--raw','-r','HEAD']).split('\n');
  if(modes.some(x=>{const name=x.split('\t')[1];
      return kinds.get(name)==='add' ? !/^:000000 100644 [a-f0-9]{40} [a-f0-9]{40} A\t/.test(x)
        : !/^:(100644|100755) \1 [a-f0-9]{40} [a-f0-9]{40} M\t/.test(x);}))
    refuse('unexpected file mode');
  // Re-verify committed image blobs against the committed manifest (covers an edited manifest).
  const imageFiles=result.files.filter(f=>f.binary);
  if(imageFiles.length) {
    const blob=(name)=>{
      const r=spawnCaptured('git',['-C',checkout,'cat-file','blob','HEAD:'+name],{maxBuffer:16*1024*1024});
      if(r.error||r.status!==0) refuse('cannot read committed blob: '+name+'\n'+subprocessFailure('git','cat-file',r));
      return r.stdout;
    };
    const dirs=new Map();
    for(const f of imageFiles) {
      const sha256=evidenceSha256(blob(f.path));
      if(sha256!==f.sha256) refuse('committed image differs from the validated patch: '+f.path);
      const dir=f.path.slice(0,f.path.lastIndexOf('/'));
      if(!dirs.has(dir)) dirs.set(dir,[]);
      dirs.get(dir).push({name:f.path.slice(dir.length+1),sha256});
    }
    for(const [dir,entries] of dirs) {
      const why=verifyEvidenceManifest(blob(dir+'/manifest.json').toString('utf8'),entries);
      if(why) refuse(why);
    }
  }
  const committedParent=exec('git',['-C',checkout,'rev-parse','HEAD^']);
  if(committedParent!==baseSha) refuse('parent mismatch after am');
  appliedSha=exec('git',['-C',checkout,'rev-parse','HEAD']);
  const latest=JSON.parse(gh(['api','repos/'+repository+'/pulls/'+prNumber]));
  if(!validPr(latest)||latest.head.sha!==baseSha) refuse('head moved before push');
  if (latest.head.ref!==pr.head.ref) refuse('branch moved before push');
  // The push token is scoped to this workflow; lease prevents overwriting another seat.
  exec('git',['-C',checkout,'-c','http.extraheader=AUTHORIZATION: basic '+Buffer.from('x-access-token:'+token).toString('base64'),
    'push','origin',appliedSha+':refs/heads/'+pr.head.ref,
    '--force-with-lease=refs/heads/'+pr.head.ref+':'+baseSha]);
  outcome='APPLIED';
  reason='patch applied; CI dispatch not confirmed';
  // GITHUB_TOKEN pushes do not trigger new workflows, so run the build and JVM
  // tests directly on the branch ref (no emulators: those run at next:review).
  // The static check runs on the next pull_request event (ready for review).
  gh(['api','--method','POST','repos/'+repository+'/actions/workflows/build-apk.yml/dispatches',
      '-f','ref='+pr.head.ref,'-f','inputs[run_ui_tests]=false']);
  reason='patch applied; build-apk workflow_dispatch requested on branch '+pr.head.ref;
  }
 } catch(error) {
  reason=(outcome==='APPLIED'?'post-push failure: ':'')+withoutCredential(error.message||error);
  // A denied GitHub issue-comment POST must not hide the original guard failure.
  // This log is diagnostic only; a workflow log is not a machine apply receipt.
  process.stderr.write('codex-apply outcome='+outcome+' reason='+reason+'\n'+
    'repository='+repository+' PR='+prNumber+' comment='+commentId+'\n');
  if(outcome==='APPLIED') process.exitCode=1;
} finally {
  if(folder) rmSync(folder,{recursive:true,force:true});
  if(!reviewOnly&&repository==='LPStruiksma/atlas-gallery'&&Number.isSafeInteger(prNumber)&&prNumber>0) {
    const body='Actor: autodev/codex-apply\nStatus: '+outcome+
      '\nComment: '+String(commentId||'unknown')+
      (appliedSha?'\nApplied SHA: '+appliedSha:'')+
      (reportedCodexSha?'\nReported Codex SHA: '+reportedCodexSha:'')+'\nReason: '+receiptReason(reason);
    try { gh(['api','--method','POST','repos/'+repository+'/issues/'+prNumber+'/comments','-f','body='+body]); }
    catch(error){process.stderr.write('receipt failed: '+withoutCredential(error.message||error)+'\n'+
      'repository='+repository+' PR='+prNumber+' comment='+commentId+'\n');process.exitCode=1;}
  }
}
if(!reviewOnly&&outcome!=='APPLIED') process.exitCode=1;
