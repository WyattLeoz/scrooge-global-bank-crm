-- The retired outreach snapshot export holds names and dates of birth until each export expires.
-- Nothing has captured an export since Engagement & Outreach stopped keeping its copy, so clear
-- them all now instead of waiting for the hourly cleanup this release removes. The previous
-- release's cleanup finds nothing left to delete. Receipts hold no client facts; both tables are
-- dropped in a later release.
DELETE FROM outreach_snapshot_client;
