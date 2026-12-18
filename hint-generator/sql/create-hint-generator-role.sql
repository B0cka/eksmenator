
CREATE ROLE hint_generator LOGIN PASSWORD :hint_password;

GRANT CONNECT ON DATABASE :"DBNAME" TO hint_generator;
GRANT USAGE ON SCHEMA public TO hint_generator;

GRANT SELECT ON ege_tasks, task_images, solved_tasks, variant_answers, variant_submissions TO hint_generator;

GRANT SELECT, INSERT, UPDATE ON task_hints TO hint_generator;
GRANT SELECT, INSERT ON hint_generation_log TO hint_generator;
GRANT SELECT, INSERT ON ai_call_usage, ai_generation_results TO hint_generator;
