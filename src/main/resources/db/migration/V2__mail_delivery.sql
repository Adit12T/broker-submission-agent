-- An approved email first goes to the outbox, then to the mail server. These columns say what the mail server answered.
alter table outbox add column delivered_at timestamptz;
alter table outbox add column delivery_error text;
