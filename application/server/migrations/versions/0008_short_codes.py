"""codes d'invitation à 4 chiffres, et essais limités par personne"""

import sqlalchemy as sa
from alembic import op

revision = "0008"
down_revision = "0007"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # Les anciens codes ne sont connus que par leur empreinte : il faut inviter à nouveau
    op.execute("DELETE FROM invitations")
    op.alter_column("invitations", "code_hash", new_column_name="code", type_=sa.String(4))
    op.add_column("users", sa.Column("join_failures", sa.Integer(), nullable=False, server_default="0"))
    op.add_column("users", sa.Column("join_failed_at", sa.DateTime(timezone=True)))


def downgrade() -> None:
    op.drop_column("users", "join_failed_at")
    op.drop_column("users", "join_failures")
    op.execute("DELETE FROM invitations")
    op.alter_column("invitations", "code", new_column_name="code_hash", type_=sa.String(64))
