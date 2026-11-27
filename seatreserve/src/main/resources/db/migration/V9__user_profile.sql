-- Optional profile details shown on the profile page and to organizers on booking lists.
ALTER TABLE app_user ADD COLUMN full_name    VARCHAR(120);
ALTER TABLE app_user ADD COLUMN phone        VARCHAR(30);
ALTER TABLE app_user ADD COLUMN organization VARCHAR(160);
ALTER TABLE app_user ADD COLUMN about        VARCHAR(500);
