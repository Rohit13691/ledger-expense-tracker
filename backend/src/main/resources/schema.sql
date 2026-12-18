CREATE TABLE IF NOT EXISTS expenses (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  description VARCHAR(120) NOT NULL,
  category VARCHAR(32) NOT NULL,
  amount DECIMAL(12, 2) NOT NULL CHECK (amount > 0),
  spent_on DATE NOT NULL
);

CREATE TABLE IF NOT EXISTS expense_imports (
  file_hash VARCHAR(64) PRIMARY KEY,
  report TEXT NOT NULL
);

ALTER TABLE expenses ADD COLUMN IF NOT EXISTS merchant VARCHAR(120);
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS merchant_key VARCHAR(160);
ALTER TABLE expenses ADD COLUMN IF NOT EXISTS receipt JSONB;

CREATE INDEX IF NOT EXISTS expenses_spent_on_idx ON expenses (spent_on);

CREATE TABLE IF NOT EXISTS merchant_rules (
  merchant_key VARCHAR(160) PRIMARY KEY,
  merchant VARCHAR(120) NOT NULL,
  category VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS category_budgets (
  id VARCHAR(255) PRIMARY KEY,
  budget_month DATE NOT NULL,
  category VARCHAR(32) NOT NULL,
  amount DECIMAL(12, 2) NOT NULL CHECK (amount > 0),
  UNIQUE (budget_month, category)
);

CREATE TABLE IF NOT EXISTS kept_duplicate_pairs (
  first_id BIGINT NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
  second_id BIGINT NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
  PRIMARY KEY (first_id, second_id),
  CHECK (first_id < second_id)
);

CREATE INDEX IF NOT EXISTS kept_duplicate_pairs_second_idx ON kept_duplicate_pairs (second_id);

CREATE TABLE IF NOT EXISTS subscriptions (
  id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  merchant VARCHAR(120) NOT NULL,
  merchant_key VARCHAR(160) NOT NULL,
  category VARCHAR(32) NOT NULL,
  amount DECIMAL(12, 2) NOT NULL CHECK (amount > 0),
  cadence VARCHAR(16) NOT NULL,
  first_renewal DATE NOT NULL,
  UNIQUE (merchant_key, category)
);
