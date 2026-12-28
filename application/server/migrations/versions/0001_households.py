"""personnes, foyers, membres et invitations"""

import sqlalchemy as sa
from alembic import op

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None

TIME = sa.DateTime(timezone=True)


def household() -> sa.Column:
    return sa.Column(
        "household_id", sa.Uuid(), sa.ForeignKey("households.id", ondelete="CASCADE"), nullable=False
    )


def upgrade() -> None:
    op.create_table(
        "users",
        sa.Column("id", sa.Uuid(), primary_key=True, server_default=sa.func.gen_random_uuid()),
        sa.Column("sub", sa.String(255), nullable=False, unique=True),
        sa.Column("first_name", sa.String(), nullable=False),
        sa.Column("created_at", TIME, nullable=False, server_default=sa.func.now()),
    )
    op.create_table(
        "households",
        sa.Column("id", sa.Uuid(), primary_key=True, server_default=sa.func.gen_random_uuid()),
        sa.Column("name", sa.String(), nullable=False),
        sa.Column("administrator_id", sa.Uuid(), sa.ForeignKey("users.id"), nullable=False),
        sa.Column("revision", sa.BigInteger(), nullable=False, server_default="0"),
        sa.Column("created_at", TIME, nullable=False, server_default=sa.func.now()),
    )
    op.create_table(
        "members",
        sa.Column("user_id", sa.Uuid(), sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        household(),
        sa.Column("joined_at", TIME, nullable=False, server_default=sa.func.now()),
    )
    op.create_index("ix_members_household_id", "members", ["household_id"])
    op.create_table(
        "invitations",
        sa.Column("code_hash", sa.String(64), primary_key=True),
        household(),
        sa.Column("expires_at", TIME, nullable=False),
        sa.Column("used_at", TIME),
    )
    op.create_index("ix_invitations_household_id", "invitations", ["household_id"])


def downgrade() -> None:
    for table in ("invitations", "members", "households", "users"):
        op.drop_table(table)
