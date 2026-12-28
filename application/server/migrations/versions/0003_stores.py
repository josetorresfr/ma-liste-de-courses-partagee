"""magasin de chaque achat, et répertoire des magasins"""

import sqlalchemy as sa
from alembic import op

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None

TEXTS = ("store_id", "store_brand", "store_name", "store_commune", "store_address")


def upgrade() -> None:
    for name in TEXTS:
        op.add_column("items", sa.Column(name, sa.String()))
    op.add_column("items", sa.Column("store_manual", sa.Boolean(), nullable=False, server_default="false"))
    op.add_column("items", sa.Column("store_at", sa.DateTime(timezone=True)))
    op.create_table(
        "stores",
        sa.Column("id", sa.String(), primary_key=True),
        sa.Column("brand", sa.String()),
        sa.Column("name", sa.String(), nullable=False),
        sa.Column("commune", sa.String()),
        sa.Column("address", sa.String()),
        sa.Column("lat", sa.Float(), nullable=False),
        sa.Column("lon", sa.Float(), nullable=False),
        sa.Column("radius", sa.Integer(), nullable=False),
    )
    op.create_index("stores_position", "stores", ["lat", "lon"])
    op.create_table(
        "directory",
        sa.Column("one", sa.Boolean(), sa.CheckConstraint("one"), primary_key=True, server_default="true"),
        sa.Column("regions", sa.String(), nullable=False),
        sa.Column("version", sa.String(), nullable=False),
        sa.Column("count", sa.Integer(), nullable=False),
        sa.Column("content", sa.LargeBinary(), nullable=False),
        sa.Column("imported_at", sa.DateTime(timezone=True), nullable=False),
    )


def downgrade() -> None:
    op.drop_table("directory")
    op.drop_table("stores")
    for name in (*TEXTS, "store_manual", "store_at"):
        op.drop_column("items", name)
