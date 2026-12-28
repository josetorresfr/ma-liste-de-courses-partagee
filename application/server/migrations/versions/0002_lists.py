"""listes, articles et opérations"""

import sqlalchemy as sa
from alembic import op

revision = "0002"
down_revision = "0001"
branch_labels = None
depends_on = None

TIME = sa.DateTime(timezone=True)


def key(name: str, table: str, ondelete: str) -> sa.Column:
    nullable = ondelete == "SET NULL"
    return sa.Column(name, sa.Uuid(), sa.ForeignKey(f"{table}.id", ondelete=ondelete), nullable=nullable)


def upgrade() -> None:
    op.create_table(
        "lists",
        sa.Column("id", sa.Uuid(), primary_key=True),
        key("household_id", "households", "CASCADE"),
        sa.Column("name", sa.String(), nullable=False),
        key("author_id", "users", "SET NULL"),
        sa.Column("created_at", TIME, nullable=False),
        sa.Column("changed_at", TIME, nullable=False),
        sa.Column("archived_at", TIME),
        sa.Column("deleted_at", TIME),
        sa.Column("revision", sa.BigInteger(), nullable=False),
    )
    op.create_index("lists_revision", "lists", ["household_id", "revision"])
    op.create_table(
        "items",
        sa.Column("id", sa.Uuid(), primary_key=True),
        key("household_id", "households", "CASCADE"),
        key("list_id", "lists", "CASCADE"),
        sa.Column("name", sa.String(), nullable=False),
        sa.Column("quantity", sa.String()),
        sa.Column("note", sa.String()),
        key("author_id", "users", "SET NULL"),
        sa.Column("created_at", TIME, nullable=False),
        sa.Column("changed_at", TIME, nullable=False),
        sa.Column("deleted_at", TIME),
        sa.Column("purchase_id", sa.Uuid()),
        key("buyer_id", "users", "SET NULL"),
        sa.Column("bought_at", TIME),
        sa.Column("revision", sa.BigInteger(), nullable=False),
    )
    op.create_index("items_revision", "items", ["household_id", "revision"])
    op.create_index("ix_items_list_id", "items", ["list_id"])
    op.create_table(
        "operations",
        sa.Column("id", sa.Uuid(), primary_key=True),
        key("household_id", "households", "CASCADE"),
        sa.Column("code", sa.String()),
        sa.Column("received_at", TIME, nullable=False, server_default=sa.func.now()),
    )
    op.create_index("ix_operations_household_id", "operations", ["household_id"])
    op.create_table("epoch", sa.Column("id", sa.Uuid(), primary_key=True))
    op.execute("INSERT INTO epoch VALUES (gen_random_uuid())")


def downgrade() -> None:
    for table in ("epoch", "operations", "items", "lists"):
        op.drop_table(table)
