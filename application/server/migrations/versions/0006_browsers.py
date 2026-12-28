"""notifications des navigateurs : leurs clés de chiffrement"""

import sqlalchemy as sa
from alembic import op

revision = "0006"
down_revision = "0005"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("devices", sa.Column("p256dh", sa.String()))
    op.add_column("devices", sa.Column("auth", sa.String()))


def downgrade() -> None:
    op.execute("DELETE FROM devices WHERE p256dh IS NOT NULL")
    op.drop_column("devices", "auth")
    op.drop_column("devices", "p256dh")
