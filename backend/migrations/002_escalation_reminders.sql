-- Repeated urgent reminders to the customer after the first escalation
ALTER TABLE alerts ADD COLUMN escalation_count integer NOT NULL DEFAULT 0;
