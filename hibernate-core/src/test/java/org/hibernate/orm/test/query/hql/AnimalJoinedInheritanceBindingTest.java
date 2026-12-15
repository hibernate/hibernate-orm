package org.hibernate.orm.test.query.hql;

import org.hibernate.testing.util.MappingTableHelper;

import org.hibernate.mapping.Component;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;

import org.hibernate.testing.orm.domain.StandardDomainModel;
import org.hibernate.testing.orm.domain.animal.Human;
import org.hibernate.testing.orm.domain.animal.Mammal;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.sameInstance;

/**
 * @author Steve Ebersole
 */
@DomainModel( standardModels = StandardDomainModel.ANIMAL )
public class AnimalJoinedInheritanceBindingTest {
	private static final org.hibernate.relational.naming.spi.PhysicalName.Factory COLUMN_NAMES =
			new org.hibernate.relational.naming.spi.PhysicalName.Factory(
					(text, quoted) -> quoted ? text : text.toUpperCase( java.util.Locale.ROOT ) );

	@Test
	public void humanEmbeddedNameUsesHumanJoinedTable(DomainModelScope scope) {
		final PersistentClass humanBinding = scope.getDomainModel().getEntityBinding( Human.class.getName() );
		final PersistentClass mammalBinding = scope.getDomainModel().getEntityBinding( Mammal.class.getName() );

		assertThat( humanBinding.getTable().getName(), is( "Human" ) );
		assertThat( mammalBinding.getTable().getName(), is( "Mammal" ) );
		assertThat( mammalBinding.hasProperty( "name" ), is( false ) );

		final Property nameProperty = humanBinding.getProperty( "name" );
		assertThat( nameProperty.getValue(), instanceOf( Component.class ) );

		final Component nameComponent = (Component) nameProperty.getValue();
		assertThat( nameComponent.getColumnContainer().requireTable().getName(), is( humanBinding.getTable().getName() ) );
		assertThat(
				nameComponent.getColumns()
						.stream()
						.map( org.hibernate.mapping.Column::getName )
						.toList(),
				containsInAnyOrder( "name_first", "name_initial", "name_last" )
		);
		assertThat(
				mammalBinding.getTable()
						.getColumns()
						.stream()
						.map( Column::getName )
						.toList(),
				containsInAnyOrder( "mammal_id_fk", "birthdate", "pregnant", "mammal_fk", "name" )
		);
		final Column mapKeyColumn = mammalBinding.getTable().getColumn( MappingTableHelper.columnName( "name", COLUMN_NAMES )  );
		assertThat( mapKeyColumn, notNullValue() );
		assertThat( mapKeyColumn.isNullable(), is( true ) );
	}
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	public void foreignKeysReferenceTheHumanTableKey(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var human = metadata.getEntityBinding( Human.class.getName() );
		int references = 0;
		for ( var namespace : metadata.getDatabase().getNamespaces() ) {
			for ( var table : namespace.getTables() ) {
				for ( var foreignKey : table.getForeignKeyCollection() ) {
					if ( Human.class.getName().equals( foreignKey.getReferencedEntityName() )
							&& foreignKey.isReferenceToPrimaryKey() ) {
						references++;
						assertThat( foreignKey.getReferencedTable(), sameInstance( human.getTable() ) );
						assertThat( foreignKey.getResolvedColumnMappings(), notNullValue() );
						for ( var pair : foreignKey.getResolvedColumnMappings().mappings() ) {
							assertThat( pair.referencedColumn(), sameInstance( human.getKey().getColumns().get( 0 ) ) );
						}
					}
				}
			}
		}
		assertThat( references > 0, is( true ) );
	}

}
