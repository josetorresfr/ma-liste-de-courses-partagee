"""français ou anglais : le choix de la personne, et la langue de chaque appareil"""

import sqlalchemy as sa
from alembic import op

revision = "0007"
down_revision = "0006"
branch_labels = None
depends_on = None


def upgrade() -> None:
    for table in ("users", "devices"):
        op.add_column(table, sa.Column("language", sa.String(2)))
        op.create_check_constraint(f"{table}_language_check", table, "language IN ('fr', 'en')")


def downgrade() -> None:
    for table in ("users", "devices"):
        op.drop_column(table, "language")
