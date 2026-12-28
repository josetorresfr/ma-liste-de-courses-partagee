"""classement automatique d'une liste terminée"""

import sqlalchemy as sa
from alembic import op

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("lists", sa.Column("archived_auto", sa.Boolean(), nullable=False, server_default="false"))


def downgrade() -> None:
    op.drop_column("lists", "archived_auto")
