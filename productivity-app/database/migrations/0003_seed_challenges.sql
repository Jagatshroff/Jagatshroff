-- 0003_seed_challenges.sql
-- Opt-in challenges. Targets are deliberately modest; none rewards screen time.
-- reading_minutes counts duration habits in the "reading" category plus focus
-- sessions linked to a task in the "reading" category.
INSERT INTO challenges (slug, title, description, metric, daily_target, duration_days, required_days) VALUES
  ('read-7', 'Seven days of reading', 'Read for at least 15 minutes on each of seven days.', 'reading_minutes', 15, 7, 7),
  ('habit-14', 'Two steady weeks', 'Complete at least one habit on ten of fourteen days.', 'habit_days', 1, 14, 10),
  ('focus-daily-7', 'Daily focus', 'Finish at least 25 minutes of focus each day for a week.', 'focus_minutes', 25, 7, 7),
  ('routine-7', 'Routine week', 'Complete at least three routine activities on five of seven days.', 'routine_days', 3, 7, 5),
  ('tasks-10', 'Ten productive days', 'Complete at least three tasks on ten of fourteen days.', 'task_days', 3, 14, 10)
ON CONFLICT (slug) DO NOTHING;
