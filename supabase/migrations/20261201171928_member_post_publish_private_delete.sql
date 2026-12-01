-- Enables owner-only post deletion and safe public/private storage transitions.
drop policy if exists "Members can delete own image and video posts" on public.media_items;
create policy "Members can delete own image and video posts"
  on public.media_items
  for delete
  to authenticated
  using (
    created_by = (select auth.uid())
    and media_type = any (array['image'::text, 'movie'::text])
    and (
      storage_path like ('user-posts/' || (select auth.uid())::text || '/%')
      or storage_path like ('private-user-posts/' || (select auth.uid())::text || '/%')
      or (coalesce(storage_path, '') = '' and coalesce(external_url, '') <> '')
    )
  );

drop policy if exists "Members can move own user post files" on storage.objects;
create policy "Members can move own user post files"
  on storage.objects
  for update
  to authenticated
  using (
    (bucket_id = 'media'
      and (storage.foldername(name))[1] = 'user-posts'
      and (storage.foldername(name))[2] = (select auth.uid())::text)
    or
    (bucket_id = 'private-user-posts'
      and (storage.foldername(name))[1] = (select auth.uid())::text)
  )
  with check (
    (bucket_id = 'media'
      and (storage.foldername(name))[1] = 'user-posts'
      and (storage.foldername(name))[2] = (select auth.uid())::text)
    or
    (bucket_id = 'private-user-posts'
      and (storage.foldername(name))[1] = (select auth.uid())::text)
  );
