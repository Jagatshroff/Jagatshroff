import type { FastifyInstance } from "fastify";
import type { AppDeps } from "../http/context.ts";

/**
 * Public pages Google Play needs as URLs: the privacy policy and the
 * account-deletion page. Served by the API so they exist wherever it runs.
 * No sign-in, no cookies, no scripts, no third-party requests.
 */
export function publicPages(app: FastifyInstance, deps: AppDeps) {
  const contact = deps.config.SUPPORT_EMAIL;

  app.get("/privacy", async (_request, reply) => {
    reply.header("cache-control", "public, max-age=3600").type("text/html; charset=utf-8");
    return page("Privacy policy", privacyBody(contact));
  });

  app.get("/delete-account", async (_request, reply) => {
    reply.header("cache-control", "public, max-age=3600").type("text/html; charset=utf-8");
    return page("Delete your Ascend account", deletionBody(contact));
  });
}

const escape = (value: string) =>
  value.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]!);

function contactLine(contact: string | undefined) {
  return contact
    ? `email <a href="mailto:${escape(contact)}">${escape(contact)}</a>`
    : "use Settings → Account in the app";
}

function page(title: string, body: string) {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>${escape(title)} · Ascend</title>
<style>
  :root { --ink: #111111; --muted: #5e5e63; --canvas: #f5f5f7; --card: #ffffff; --accent: #b54500; }
  @media (prefers-color-scheme: dark) { :root { --ink: #f5f5f7; --muted: #a1a1a6; --canvas: #000000; --card: #1c1c1e; --accent: #ff8a1f; } }
  * { box-sizing: border-box; }
  body { margin: 0; background: var(--canvas); color: var(--ink); font: 17px/1.55 -apple-system, BlinkMacSystemFont, "SF Pro Text", "Segoe UI", Roboto, system-ui, sans-serif; -webkit-font-smoothing: antialiased; }
  main { max-width: 680px; margin: 0 auto; padding: 56px 24px 80px; }
  .brand { font-weight: 600; letter-spacing: -0.01em; display: flex; align-items: center; gap: 8px; margin-bottom: 32px; }
  .dot { width: 10px; height: 10px; border-radius: 50%; background: #ff7a00; }
  h1 { font-size: 40px; line-height: 1.1; letter-spacing: -0.025em; margin: 0 0 8px; }
  h2 { font-size: 22px; letter-spacing: -0.015em; margin: 40px 0 8px; }
  p, li { color: var(--ink); }
  .muted { color: var(--muted); }
  section.card { background: var(--card); border-radius: 18px; padding: 24px; margin: 24px 0; }
  a { color: var(--accent); }
  ul { padding-left: 1.2em; }
  li + li { margin-top: 6px; }
</style>
</head>
<body><main><div class="brand"><span class="dot"></span>Ascend</div>${body}</main></body>
</html>`;
}

function privacyBody(contact: string | undefined) {
  return `
<h1>Privacy policy</h1>
<p class="muted">Effective 13 December 2026</p>
<p>Ascend helps you plan your days, keep routines and habits, and focus. This page explains what the app stores, why, who else handles it, and how to get it back or delete it.</p>

<h2>What we collect</h2>
<ul>
  <li><strong>Account</strong>: your email address and sign-in details, held by our sign-in provider, Clerk. Ascend never sees or stores your password. If you continue with Google or Apple, they share your name, email address and, for Google, your profile picture with Clerk; Apple may give a private relay address instead of your email. Ascend never receives your Google or Apple password.</li>
  <li><strong>Profile</strong>: a display name, an age range, your time zone, and optionally a picture link.</li>
  <li><strong>Planning answers</strong>: what you tell us during setup: sleep times, fixed commitments, goals, preferred times, the activities you want, and the challenges you'd like help with.</li>
  <li><strong>What you create</strong>: tasks, routines, habits and their logs, goals and milestones, focus sessions with your reflections, challenge progress and points.</li>
  <li><strong>Focus blocking</strong>: the names of the apps you choose to pause during a focus session (for example <em>com.example.video</em>), and how often a paused app was opened. Your general phone usage and screen time stay on your phone and are never sent to us.</li>
  <li><strong>Break the Cycle</strong>: the habits you want to change, triggers, and urge or lapse entries. The text you write here is encrypted before it is stored.</li>
  <li><strong>Premium</strong>: whether your account has Premium, of which kind, and until when.</li>
  <li><strong>Technical logs</strong>: for each request, the time, the path (without search terms) and the result, kept for troubleshooting. Logs never contain what you wrote, your password, your session token or your IP address. To slow down password-guessing, the address of a failed sign-in is held in memory for one minute and then forgotten.</li>
</ul>
<p>We don't use advertising, analytics or tracking SDKs, and we don't collect your location, contacts, photos or messages.</p>

<h2>How we use it</h2>
<ul>
  <li>To run the features you use: your plan, reminders, statistics, reports and focus sessions.</li>
  <li>To award points and show the leaderboard. Only your display name, picture link and points appear there, and you can hide yourself in Settings at any time. Break the Cycle is never part of points, challenges, reports shared with anyone, or the leaderboard.</li>
  <li>To keep the service secure, for example by limiting repeated failed sign-ins.</li>
</ul>
<p>We don't sell your data, and we don't use it for advertising.</p>

<h2>Who else handles it</h2>
<ul>
  <li><strong>Clerk</strong> provides sign-in and holds your email address and credentials. Google and Apple are involved only when you choose to sign in with them.</li>
  <li><strong>Our hosting and database providers</strong> store the data above on our behalf.</li>
  <li><strong>Anthropic</strong> (only when AI planning is switched on): to draft your plan we send your weekly schedule shape, chosen activities, goals and preferred times. We don't send your name, email, age range, Break the Cycle entries or anything else. Anthropic processes this on our behalf to return a draft.</li>
</ul>
<p>Each of these acts as a service provider under contract. We don't share your data with anyone else, except where the law requires it.</p>

<h2>Security</h2>
<p>Data travels over HTTPS only. Every request is checked against your signed-in session, and the database itself enforces that each account can read only its own rows. Break the Cycle text is encrypted with AES-256-GCM.</p>

<h2>Keeping and deleting your data</h2>
<p>We keep your data while your account exists. You can download a copy at any time from <strong>Settings → Your data</strong>. Deleting your account (<strong>Settings → Account → Delete my account</strong>, or see <a href="/delete-account">how to delete your account</a>) removes your sign-in account and every record above straight away. Request logs are kept for up to 30 days, and backups for up to 35 days, before they too are gone.</p>

<h2>Children</h2>
<p>Ascend is for people aged 13 and over. It isn't directed at children under 13, and we don't knowingly collect their data. If you believe a child under 13 has an account, contact us and we'll delete it.</p>

<h2>Your rights</h2>
<p>You can see, export, correct and delete your data in the app. Depending on where you live you may have further rights, such as objecting to processing or complaining to a data protection authority. To exercise any of them, ${contactLine(contact)}.</p>

<h2>Changes</h2>
<p>If this policy changes, we'll update the date above and, for significant changes, tell you in the app before they take effect.</p>
`;
}

function deletionBody(contact: string | undefined) {
  return `
<h1>Delete your Ascend account</h1>
<p>You can delete your account and all of its data whenever you like.</p>
<section class="card">
  <h2 style="margin-top:0">In the app</h2>
  <ol>
    <li>Open Ascend and go to <strong>More → Settings</strong>.</li>
    <li>Under <strong>Account</strong>, tap <strong>Delete my account…</strong></li>
    <li>Type DELETE to confirm.</li>
  </ol>
  <p class="muted">Deletion is immediate.</p>
</section>
<section class="card">
  <h2 style="margin-top:0">Without the app</h2>
  <p>If you no longer have the app, ${contact ? `email <a href="mailto:${escape(contact)}?subject=Delete%20my%20Ascend%20account">${escape(contact)}</a> from the address you signed up with, with the subject “Delete my Ascend account”. We'll confirm the request with you and delete the account within 7 days.` : "reinstall it, sign in and follow the steps above."}</p>
</section>
<h2>What is deleted</h2>
<p>Your sign-in account, profile, planning answers, plans, tasks, routines, habits, goals, focus sessions, Break the Cycle entries, points, challenge progress and Premium status. Nothing is kept except request logs for up to 30 days and backups for up to 35 days, which then expire. Lifetime Premium tied to the account ends when the account is deleted.</p>
<p><a href="/privacy">Privacy policy</a></p>
`;
}
