-- =====================================================================
-- ClassAI Live Group - Supabase hardening (run in Supabase > SQL Editor)
-- STEP 1 is safe to run any time. The app works with or without it,
-- but with it the Teacher PIN is checked INSIDE the database and is never
-- downloaded to a phone.
-- =====================================================================

-- STEP 1: PIN helper functions --------------------------------------------
create or replace function public.classai_pin_status(p_code text)
returns table(class_exists boolean, has_pin boolean)
language sql security definer set search_path = public as $$
  select exists(select 1 from class_settings where class_code = p_code),
         exists(select 1 from class_settings where class_code = p_code
                and coalesce(trim(teacher_pin), '') <> '');
$$;

create or replace function public.classai_verify_pin(p_code text, p_pin_hash text, p_pin_plain text)
returns boolean language plpgsql security definer set search_path = public as $$
declare stored text;
begin
  select teacher_pin into stored from class_settings where class_code = p_code;
  if stored is null or trim(stored) = '' then return true; end if;
  if stored = p_pin_hash then return true; end if;
  if stored = p_pin_plain then                       -- legacy plain-text PIN: upgrade it
    update class_settings set teacher_pin = p_pin_hash where class_code = p_code;
    return true;
  end if;
  return false;
end; $$;

create or replace function public.classai_set_pin(p_code text, p_old_hash text, p_new_hash text)
returns boolean language plpgsql security definer set search_path = public as $$
declare stored text; row_exists boolean;
begin
  if coalesce(trim(p_new_hash), '') = '' then return false; end if;
  select true, teacher_pin into row_exists, stored from class_settings where class_code = p_code;
  if row_exists is null then
    insert into class_settings (class_code, teacher_pin, student_activity, doubts_log)
    values (p_code, p_new_hash, '{}'::jsonb, '[]'::jsonb);
    return true;
  end if;
  if coalesce(trim(stored), '') <> '' and stored <> coalesce(p_old_hash, '') then
    return false;                                     -- must know the current PIN
  end if;
  update class_settings set teacher_pin = p_new_hash where class_code = p_code;
  return true;
end; $$;

grant execute on function public.classai_pin_status(text) to anon, authenticated;
grant execute on function public.classai_verify_pin(text, text, text) to anon, authenticated;
grant execute on function public.classai_set_pin(text, text, text) to anon, authenticated;

-- If student_activity / doubts_log are TEXT/JSON (not JSONB) columns, change the
-- '{}'::jsonb / '[]'::jsonb casts above to match before running.

-- STEP 2 (optional, recommended AFTER Step 1 works): hide & protect teacher_pin
-- from the public API. Only the functions above can then read/change it.
-- Run only after confirming the app works with Step 1.
--
-- revoke select, insert, update on public.class_settings from anon;
-- grant select (class_code, api_key_encrypted, ai_model, student_activity, doubts_log, updated_at)
--   on public.class_settings to anon;
-- grant insert (class_code, api_key_encrypted, ai_model, student_activity, doubts_log, updated_at)
--   on public.class_settings to anon;
-- grant update (api_key_encrypted, ai_model, student_activity, doubts_log, updated_at)
--   on public.class_settings to anon;
