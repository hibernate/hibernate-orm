package org.hibernate.orm.test.foreignkeys.disabled;

import jakarta.persistence.CascadeType;
import jakarta.persistence.AssociationOverride;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.mapping.Table;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.io.Serializable;
import java.util.Collection;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;


/**
 * {@inheritDoc}
 *
 * @author Yanming Zhou
 */
@JiraKey(value = "HHH-14229")
public class OneToManyBidirectionalForeignKeyTest {

	private static final String TABLE_NAME_PLAIN = "plain";
	private static final String TABLE_NAME_WITH_ON_DELETE = "cascade_delete";

	@Test
	public void testForeignKeyShouldNotBeCreated() {
		try (StandardServiceRegistry serviceRegistry = ServiceRegistryUtil.serviceRegistry()) {
			Metadata metadata = MetadataBuildingTestHelper.buildMetadata(
					serviceRegistry,
					PlainTreeEntity.class,
					TreeEntityWithOnDelete.class
			);
			assertThat( findTable( metadata, TABLE_NAME_PLAIN ).getForeignKeyCollection().isEmpty() )
					.isTrue();
			assertThat( findTable( metadata, TABLE_NAME_WITH_ON_DELETE ).getForeignKeyCollection().isEmpty() )
					.isFalse();
		}
	}

	private static Table findTable(Metadata metadata, String tableName) {
		return StreamSupport.stream( metadata.getDatabase().getNamespaces().spliterator(), false )
				.flatMap( namespace -> namespace.getTables().stream() ).filter( t -> t.getName().equals( tableName ) )
				.findFirst().orElse( null );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void inverseCascadeSelectsTheIdentifierApplication() {
		try ( var registry = ServiceRegistryUtil.serviceRegistry() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry,
					ReusedCascadeOwner.class,
					ReusedCascadeRow.class,
					ReusedCascadeId.class,
					ReusedCascadeLink.class
			);
			final var table = metadata.getEntityBinding( ReusedCascadeRow.class.getName() ).getTable();
			assertThat( table.getForeignKeyCollection() ).singleElement().satisfies( key -> {
				assertThat( key.getColumns() ).extracting( org.hibernate.mapping.Column::getName ).containsExactly( "left_owner" );
				assertThat( key.getOnDeleteAction() ).isEqualTo( OnDeleteAction.CASCADE );
			} );
		}
	}

	@Entity(name = "ReusedCascadeOwner")
	static class ReusedCascadeOwner {
		@Id
		Long id;
		@OneToMany(mappedBy = "id.left.owner")
		@OnDelete(action = OnDeleteAction.CASCADE)
		Collection<ReusedCascadeRow> rows;
	}

	@Entity(name = "ReusedCascadeRow")
	static class ReusedCascadeRow {
		@EmbeddedId
		ReusedCascadeId id;
	}

	@Embeddable
	static class ReusedCascadeId implements Serializable {
		@Embedded
		@AssociationOverride(
				name = "owner",
				joinColumns = @JoinColumn(name = "left_owner"),
				foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT)
		)
		ReusedCascadeLink left;
		@Embedded
		@AssociationOverride(
				name = "owner",
				joinColumns = @JoinColumn(name = "right_owner"),
				foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT)
		)
		ReusedCascadeLink right;
	}

	@Embeddable
	static class ReusedCascadeLink implements Serializable {
		@ManyToOne
		@JoinColumn(foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT))
		ReusedCascadeOwner owner;
	}

	@Entity
	@jakarta.persistence.Table(name = TABLE_NAME_PLAIN)
	public static class PlainTreeEntity {

		@Id
		private Long id;

		@ManyToOne
		@JoinColumn(foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT))
		private PlainTreeEntity parent;

		@OneToMany(mappedBy = "parent")
		// workaround
		// @org.hibernate.annotations.ForeignKey(name = "none")
		private Collection<PlainTreeEntity> children = new ArrayList<>( 0 );
	}

	@Entity
	@jakarta.persistence.Table(name = TABLE_NAME_WITH_ON_DELETE)
	public static class TreeEntityWithOnDelete {

		@Id
		private Long id;

		@ManyToOne
		@JoinColumn(foreignKey = @ForeignKey(value = ConstraintMode.NO_CONSTRAINT))
		private TreeEntityWithOnDelete parent;

		@OneToMany(mappedBy = "parent", cascade = CascadeType.REMOVE)
		@OnDelete(action = OnDeleteAction.CASCADE)
		private Collection<TreeEntityWithOnDelete> children = new ArrayList<>( 0 );

	}

}
