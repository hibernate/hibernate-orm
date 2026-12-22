package org.hibernate.persister.entity.mutation;

import java.util.HashMap;
import java.util.Map;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.persister.entity.EntityPersister;

/// The JDBC types of the columns of the tables of an entity hierarchy, by table
/// and column name, for the statements which copy the rows of the tables.
///
/// A column which no selectable of the hierarchy maps, for example the column of
/// an aggregate embeddable, has an untyped mapping, which suffices for a column
/// which is only copied.
///
/// @author Gavin King
/// @since 8.1
final class ColumnTypes {
	private final Map<String, Map<String, JdbcMapping>> types = new HashMap<>();
	private final JdbcMapping untyped;

	ColumnTypes(EntityPersister rootPersister, SessionFactoryImplementor factory) {
		untyped = factory.getTypeConfiguration().getBasicTypeForJavaType( Object.class );
		addEntity( rootPersister );
		for ( var subtype : rootPersister.getSubMappingTypes() ) {
			addEntity( subtype.getEntityPersister() );
		}
	}

	private void addEntity(EntityPersister persister) {
		for ( var table : persister.getTableMappings() ) {
			table.getKeyMapping().forEachKeyColumn( (position, column) -> add( table.getTableName(), column ) );
		}
		persister.forEachSelectable( (index, selectable) -> {
			if ( !selectable.isFormula() ) {
				add( selectable.getContainingTableExpression(), selectable );
			}
		} );
		final var discriminatorMapping = persister.getDiscriminatorMapping();
		if ( discriminatorMapping != null && !discriminatorMapping.isFormula() ) {
			add( discriminatorMapping.getContainingTableExpression(), discriminatorMapping );
		}
	}

	void add(String tableName, SelectableMapping selectable) {
		types.computeIfAbsent( tableName, name -> new HashMap<>() )
				.putIfAbsent( selectable.getSelectionExpression(), selectable.getJdbcMapping() );
	}

	JdbcMapping get(String tableName, String columnName) {
		final var tableTypes = types.get( tableName );
		final var type = tableTypes == null ? null : tableTypes.get( columnName );
		return type == null ? untyped : type;
	}
}
