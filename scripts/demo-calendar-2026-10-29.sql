-- Demo calendar for 29/10/2026 (Vietnam time). Keeps accounts, cases and workflow progress.
BEGIN;
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';
UPDATE thesis_rounds SET active=true,
 registration_opens_at='2026-10-01 00:00:00+07',
 registration_closes_at='2026-11-30 23:59:59+07'
WHERE id='52794314-3c72-49e7-9089-8b92cc23c766';
UPDATE round_step_windows SET opens_at='2026-10-01 00:00:00+07',closes_at='2026-11-30 23:59:59+07'
WHERE round_id='52794314-3c72-49e7-9089-8b92cc23c766';
INSERT INTO round_step_windows(id,round_id,step_key,opens_at,closes_at,before_open_hours,before_close_hours,after_close_hours)
SELECT gen_random_uuid()::text,r.id,ws.step_key,r.registration_opens_at,r.registration_closes_at,0,0,0
FROM thesis_rounds r JOIN workflow_templates wt ON wt.process_definition_id=r.workflow_definition_id
JOIN workflow_steps ws ON ws.template_id=wt.id
WHERE r.id='52794314-3c72-49e7-9089-8b92cc23c766'
ON CONFLICT(round_id,step_key) DO NOTHING;
UPDATE act_ru_task task SET due_date_=timestamp '2026-10-29 09:00:00' + make_interval(days=>coalesce(ws.due_days,5)),rev_=task.rev_+1
FROM theses t JOIN thesis_rounds r ON r.id=t.phase_id
JOIN workflow_templates wt ON wt.process_definition_id=r.workflow_definition_id
JOIN workflow_steps ws ON ws.template_id=wt.id
WHERE r.id='52794314-3c72-49e7-9089-8b92cc23c766' AND task.proc_inst_id_=t.process_instance_id AND task.task_def_key_=ws.step_key;
DO $check$
BEGIN
 IF EXISTS(SELECT 1 FROM thesis_rounds r JOIN semesters s ON s.id=r.semester_id JOIN academic_years y ON y.id=s.academic_year_id
 WHERE r.id='52794314-3c72-49e7-9089-8b92cc23c766' AND
 (date '2026-10-29' NOT BETWEEN s.starts_on AND s.ends_on OR date '2026-10-29' NOT BETWEEN y.starts_on AND y.ends_on
 OR r.registration_opens_at::date<s.starts_on OR r.registration_closes_at::date>s.ends_on)) THEN
 RAISE EXCEPTION 'Demo dates fall outside semester or academic year'; END IF;
 IF EXISTS(SELECT 1 FROM round_step_windows WHERE round_id='52794314-3c72-49e7-9089-8b92cc23c766'
 AND NOT (timestamptz '2026-10-29 12:00:00+07' BETWEEN opens_at AND closes_at)) THEN
 RAISE EXCEPTION 'A step is not open on demo date'; END IF;
END $check$;
COMMIT;
SELECT name,active,registration_opens_at,registration_closes_at FROM thesis_rounds;
SELECT count(*) AS demo_windows,min(opens_at),max(closes_at) FROM round_step_windows WHERE round_id='52794314-3c72-49e7-9089-8b92cc23c766';
