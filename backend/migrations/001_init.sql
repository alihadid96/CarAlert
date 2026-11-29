-- CarAlert initial schema
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name          text NOT NULL,
  email         text NOT NULL UNIQUE,
  password_hash text NOT NULL,
  phone         text,
  lang          text NOT NULL DEFAULT 'ar',
  created_at    timestamptz NOT NULL DEFAULT now()
);

-- Settings of the single admin (the business owner who manages customers)
CREATE TABLE notification_settings (
  user_id                uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  push_enabled           boolean NOT NULL DEFAULT true,   -- admin Android push at all
  admin_copy_all         boolean NOT NULL DEFAULT false,  -- push a copy of every customer alert to the admin
  admin_on_escalation    boolean NOT NULL DEFAULT true,   -- push/alarm to admin when a customer does not acknowledge
  telegram_enabled       boolean NOT NULL DEFAULT false,  -- admin's own Telegram copy
  telegram_chat_id       bigint,
  escalation_seconds     integer NOT NULL DEFAULT 60 CHECK (escalation_seconds BETWEEN 15 AND 600)
);

-- Customers: they never install anything. They only get the sticker and link Telegram once.
CREATE TABLE customers (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name              text NOT NULL,
  phone             text,                    -- for the admin's reference only; never shown publicly
  notes             text,
  telegram_chat_id  bigint,
  telegram_name     text,
  link_code         text UNIQUE,             -- one-time code for t.me/<bot>?start=<code>; cleared once used
  linked_at         timestamptz,
  created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX customers_user_idx ON customers(user_id);
CREATE INDEX customers_chat_idx ON customers(telegram_chat_id);

CREATE TABLE telegram_links (
  code        text PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  expires_at  timestamptz NOT NULL
);

CREATE TABLE devices (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  fcm_token   text NOT NULL UNIQUE,
  role        text NOT NULL DEFAULT 'owner' CHECK (role IN ('owner')),
  label       text,
  created_at  timestamptz NOT NULL DEFAULT now(),
  last_seen   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX devices_user_idx ON devices(user_id);

CREATE TABLE cars (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  customer_id uuid NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
  name        text NOT NULL,
  brand       text NOT NULL DEFAULT '',
  model       text NOT NULL DEFAULT '',
  color       text NOT NULL DEFAULT '',
  plate       text,
  qr_code     text NOT NULL UNIQUE,           -- random, unguessable; the only thing in the QR URL
  active      boolean NOT NULL DEFAULT true,
  scan_count  integer NOT NULL DEFAULT 0,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX cars_user_idx ON cars(user_id);
CREATE INDEX cars_customer_idx ON cars(customer_id);

CREATE TABLE alerts (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  ref               text NOT NULL UNIQUE,     -- short human-readable alert ID shown to the visitor
  car_id            uuid NOT NULL REFERENCES cars(id) ON DELETE CASCADE,
  customer_id       uuid NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
  user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  type              text NOT NULL CHECK (type IN ('double_parked','window_open','door_open','hit','other')),
  message           text,
  idempotency_key   text NOT NULL,
  ip_hash           text,
  ack_token_hash    text NOT NULL,
  created_at        timestamptz NOT NULL DEFAULT now(),
  -- initial notification job
  notify_state      text NOT NULL DEFAULT 'queued' CHECK (notify_state IN ('queued','sending','done')),
  notify_result     jsonb,
  -- acknowledgement
  acknowledged_at   timestamptz,
  ack_via           text,
  -- escalation job
  escalation_state  text NOT NULL DEFAULT 'scheduled'
                    CHECK (escalation_state IN ('scheduled','running','done','cancelled')),
  escalate_at       timestamptz NOT NULL,
  escalated_at      timestamptz,
  escalation_result jsonb,
  UNIQUE (car_id, idempotency_key)
);
CREATE INDEX alerts_user_created_idx ON alerts(user_id, created_at DESC);
CREATE INDEX alerts_car_created_idx ON alerts(car_id, created_at DESC);
CREATE INDEX alerts_notify_queue_idx ON alerts(notify_state) WHERE notify_state <> 'done';
CREATE INDEX alerts_escalation_queue_idx ON alerts(escalate_at) WHERE escalation_state IN ('scheduled','running');

CREATE TABLE used_challenges (
  salt     text PRIMARY KEY,
  used_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE kv (
  key    text PRIMARY KEY,
  value  text NOT NULL
);
