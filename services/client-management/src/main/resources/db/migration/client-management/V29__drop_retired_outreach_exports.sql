-- The retired outreach snapshot export's tables. V28 cleared their client facts, and neither the
-- previous release nor this one reads or writes them. Their expiry index goes with them.
-- No CASCADE: a table outside this list that still depended on one of these would stop the drop.
DROP TABLE outreach_snapshot_client, outreach_snapshot_receipt;
