package org.hibernate.metamodel.mapping.ordering.ast;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;

import org.hibernate.annotations.Audited;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseImpl;
import org.hibernate.sql.ast.spi.query.from.AuxiliaryTableReference;
import org.hibernate.sql.ast.spi.query.from.CollectionTableGroup;
import org.hibernate.sql.ast.spi.query.from.CorrelatedPluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.DelegatingTableGroup;
import org.hibernate.sql.ast.spi.query.from.LazyTableGroup;
import org.hibernate.sql.ast.spi.query.from.MappedByTableGroup;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.OneToManyTableGroup;
import org.hibernate.sql.ast.spi.query.from.PluralTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.StandardVirtualTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableGroupProducer;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@DomainModel(annotatedClasses = {
		ColumnReferenceTest.Owner.class,
		ColumnReferenceTest.BaseItem.class,
		ColumnReferenceTest.Item.class
})
@SessionFactory(exportSchema = false)
class ColumnReferenceTest {
	@ParameterizedTest(name = "{0}, audit={1}")
	@MethodSource("tableGroups")
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void orderingThroughTableGroupWrappers(String wrapper, boolean audit, SessionFactoryScope scope) {
		final var collection = collectionTableGroup( audit, scope );
		final var wrapped = wrap( wrapper, collection, scope );
		// These columns belong to the collection and are not attributes of Item.
		assertSame(
				collection.getPrimaryTableReference(),
				new ColumnReference( "owner_id", false ).getTableReference( wrapped )
		);
		assertSame(
				collection.getPrimaryTableReference(),
				new ColumnReference( "item_position", false ).getTableReference( wrapped )
		);
		assertSame(
				collection.getElementTableGroup().getPrimaryTableReference(),
				new ColumnReference( "display_name", false ).getTableReference( wrapped )
		);
	}

	static Stream<Arguments> tableGroups() {
		return Stream.of( "direct", "delegating", "virtual", "mappedBy", "correlated", "lazy", "nested" )
				.flatMap( wrapper -> Stream.of( false, true ).map( audit -> arguments( wrapper, audit ) ) );
	}

	private static PluralTableGroup collectionTableGroup(boolean audit, SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var mappings = factory.getMappingMetamodel();
		final var collection = mappings.getCollectionDescriptor( Owner.class.getName() + ".items" );
		final var attribute = collection.getAttributeMapping();
		final var path = new NavigablePath( collection.getRole() );
		final var item = mappings.getEntityDescriptor( Item.class );
		final var tableName = collection.getTableName();
		final var element = new StandardTableGroup(
				true,
				path.append( "{element}" ),
				item,
				"e",
				audit
						? new AuxiliaryTableReference( item.getAuxiliaryMapping().resolveTableName( tableName ), tableName, "e" )
						: new NamedTableReference( tableName, "e" ),
				null,
				factory
		);
		if ( !audit ) {
			return new OneToManyTableGroup( attribute, element, factory );
		}
		final var membership = new CollectionTableGroup(
				true,
				path,
				attribute,
				false,
				null,
				new AuxiliaryTableReference( attribute.getAuxiliaryMapping().resolveTableName( tableName ), tableName, "m" ),
				true,
				new SqlAliasBaseImpl( "m" ),
				table -> false,
				null,
				factory
		);
		membership.registerElementTableGroup( new TableGroupJoin( element.getNavigablePath(), SqlAstJoinType.INNER, element ) );
		return membership;
	}

	private static TableGroup wrap(String wrapper, TableGroup delegate, SessionFactoryScope scope) {
		final var path = delegate.getNavigablePath().append( "wrapped" );
		final var producer = (TableGroupProducer) delegate.getModelPart();
		return switch ( wrapper ) {
			case "direct" -> delegate;
			case "delegating" -> new DelegatingTableGroup() {
				@Override
				protected TableGroup getTableGroup() {
					return delegate;
				}
			};
			case "virtual" -> new StandardVirtualTableGroup( path, producer, delegate, false );
			case "mappedBy" -> new MappedByTableGroup(
					path,
					producer,
					delegate,
					false,
					delegate,
					(mapping, navigablePath, modelPart) -> false
			);
			case "correlated" -> new CorrelatedPluralTableGroup(
					delegate,
					new SqlAliasBaseImpl( "c" ),
					new QuerySpec( false ),
					predicate -> {},
					scope.getSessionFactory()
			);
			case "lazy" -> new LazyTableGroup(
					true,
					path,
					false,
					() -> delegate,
					(mapping, navigablePath, modelPart) -> false,
					producer,
					null,
					new SqlAliasBaseImpl( "l" ),
					scope.getSessionFactory(),
					null
			);
			case "nested" -> wrap( "virtual", wrap( "delegating", delegate, scope ), scope );
			default -> throw new IllegalArgumentException( wrapper );
		};
	}

	@Audited
	@Entity(name = "Owner")
	static class Owner {
		@Id
		int id;
		@OneToMany
		@JoinColumn(name = "owner_id")
		@OrderColumn(name = "item_position")
		List<Item> items = new ArrayList<>();
	}

	@Audited
	@Entity(name = "BaseItem")
	@Inheritance(strategy = InheritanceType.JOINED)
	static class BaseItem {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "Item")
	static class Item extends BaseItem {
		@Column(name = "display_name")
		String name;
	}
}
