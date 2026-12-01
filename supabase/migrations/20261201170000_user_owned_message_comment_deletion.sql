-- Ownership-aware deletion for Inbox messages and media comments.
-- Applied to Supabase project mgjrrgsbddppffnvnmgs on 2026-12-01.
alter table public.media_comments
  add column if not exists user_id uuid references auth.users(id) on delete set null;

create index if not exists media_comments_user_id_idx
  on public.media_comments(user_id);

drop policy if exists "Users can delete their own inbox messages" on public.messages;
create policy "Users can delete their own inbox messages"
  on public.messages for delete
  to authenticated
  using ((select auth.uid()) = sender_id);

drop policy if exists "Users can delete their own media comments" on public.media_comments;
create policy "Users can delete their own media comments"
  on public.media_comments for delete
  to authenticated
  using ((select auth.uid()) = user_id);

drop policy if exists "Public can add comments" on public.media_comments;
create policy "Public can add comments"
  on public.media_comments for insert
  to anon, authenticated
  with check (
    length(trim(visitor_name)) between 1 and 60
    and length(trim(comment_text)) between 1 and 1000
    and (user_id is null or user_id = (select auth.uid()))
  );

-- Ordinary users may not delete their posts; admins retain their existing policy.
drop policy if exists "Members can delete own image and video posts" on public.media_items;

-- Prevent client roles from using TRUNCATE, which bypasses row-level DELETE policies.
revoke truncate on all tables in schema public from anon, authenticated;
revoke delete on public.messages, public.media_comments from anon;
grant delete on public.messages, public.media_comments to authenticated;
