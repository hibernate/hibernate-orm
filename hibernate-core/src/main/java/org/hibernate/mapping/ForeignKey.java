package org.hibernate.mapping;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.Metadata;

import static org.hibernate.internal.util.StringHelper.qualify;

/**
 * A mapping model object representing a {@linkplain jakarta.persistence.ForeignKey foreign key} constraint.
 *
 * @author Gavin King
 */
public class ForeignKey extends Constraint {

	private Table referencedTable;
	private String referencedEntityName;
	private String keyDefinition;
	private OnDeleteAction onDeleteAction;
	private final List<Column> referencedColumns = new ArrayList<>();
	private boolean creationEnabled = true;
	private @Nullable ForeignKeyColumnMappings resolvedColumnMappings;

	public ForeignKey(Table table) {
		super( table );
	}

	@Internal
	public @Nullable ForeignKeyColumnMappings getResolvedColumnMappings() {
		return resolvedColumnMappings;
	}

	@Internal
	public void setResolvedColumnMappings(ForeignKeyColumnMappings mappings) {
		validateResolvedColumnMappings( mappings );
		if ( resolvedColumnMappings != null
				&& ( !resolvedColumnMappings.mappings().containsAll( mappings.mappings() )
				|| !mappings.mappings().containsAll( resolvedColumnMappings.mappings() ) ) ) {
			throw new MappingException( "Conflicting resolved column pairs for foreign key on table '"
					+ getTable().getName() + "'" );
		}
		resolvedColumnMappings = mappings;
	}

	private void validateResolvedColumnMappings(ForeignKeyColumnMappings mappings) {
		final var localColumns = mappings.mappings().stream().map( ForeignKeyColumnMapping::column ).toList();
		if ( localColumns.size() != getColumnSpan()
				|| !localColumns.containsAll( getColumns() )
				|| !getColumns().containsAll( localColumns )
				|| referencedTable == null
				|| mappings.mappings().stream().anyMatch( mapping -> mapping.referencedColumn() == null
						|| getTable().getColumn( mapping.column() ) != mapping.column()
						|| referencedTable.getColumn( mapping.referencedColumn() ) != mapping.referencedColumn() )
				|| mappings.mappings().stream().map( ForeignKeyColumnMapping::referencedColumn ).distinct().count()
						!= mappings.mappings().size() ) {
			throw new MappingException( "Resolved column pairs do not match foreign key on table '"
					+ getTable().getName() + "'" );
		}
	}

	@Override
	public String getExportIdentifier() {
		// Not sure name is always set.  Might need some implicit naming
		return qualify( getTableExportIdentifier(), "FK-" + getName() );
	}

	public void disableCreation() {
		creationEnabled = false;
	}

	public boolean isCreationEnabled() {
		return creationEnabled;
	}

	@Override
	public void setName(String name) {
		super.setName( name );
		// the FK name "none" was a magic value in the hbm.xml
		// mapping language that indicated to not create a FK
		if ( "none".equals( name ) ) {
			disableCreation();
		}
	}

	public Table getReferencedTable() {
		return referencedTable;
	}

	private void appendColumns(StringBuilder stringBuilder, Iterator<Column> columns) {
		while ( columns.hasNext() ) {
			final var column = columns.next();
			stringBuilder.append( column.getName() );
			if ( columns.hasNext() ) {
				stringBuilder.append( "," );
			}
		}
	}

	public void setReferencedTable(Table referencedTable) throws MappingException {
		this.referencedTable = referencedTable;
	}

	/**
	 * Validates that column span of the foreign key and the primary key is the same.
	 * <p>
	 * Furthermore it aligns the length of the underlying tables columns.
	 */
	public void alignColumns() {
		if ( resolvedColumnMappings != null ) {
			validateResolvedColumnMappings( resolvedColumnMappings );
		}
		if ( isReferenceToPrimaryKey() ) {
			final int columnSpan = getColumnSpan();
			final var primaryKey = referencedTable.getPrimaryKey();
			if ( primaryKey.getColumnSpan() != columnSpan ) {
				throw new MappingException( unalignedColumnsMessage( primaryKey ) );
			}
			if ( resolvedColumnMappings != null ) {
				final var orderedColumns = new ArrayList<Column>( columnSpan );
				for ( var targetColumn : primaryKey.getColumns() ) {
					Column localColumn = null;
					for ( var mapping : resolvedColumnMappings.mappings() ) {
						if ( targetColumn == mapping.referencedColumn() ) {
							localColumn = mapping.column();
							break;
						}
					}
					if ( localColumn == null || orderedColumns.contains( localColumn ) ) {
						throw new MappingException( "Resolved foreign key on table '" + getTable().getName()
								+ "' no longer matches referenced primary key '" + referencedTable.getName() + "'" );
					}
					orderedColumns.add( localColumn );
				}
				getColumns().clear();
				getColumns().addAll( orderedColumns );
			}

			//TODO: shouldn't this happen even for non-PK references?
			for ( int i = 0; i<columnSpan; i++ ) {
				final var referencedColumn = primaryKey.getColumn(i);
				final var referencingColumn = getColumn(i);
				referencingColumn.setLength( referencedColumn.getLength() );
				referencingColumn.setScale( referencedColumn.getScale() );
				referencingColumn.setPrecision( referencedColumn.getPrecision() );
				referencingColumn.setArrayLength( referencedColumn.getArrayLength() );
			}
		}
	}

	private String unalignedColumnsMessage(PrimaryKey primaryKey) {
		final var message = new StringBuilder();
		message.append( "Foreign key (" ).append( getName() ).append( ":" )
				.append( getTable().getName() )
				.append( " [" );
		appendColumns( message, getColumns().iterator() );
		message.append( "])" )
				.append( ") must have same number of columns as the referenced primary key (" )
				.append( referencedTable.getName() )
				.append( " [" );
		appendColumns( message, primaryKey.getColumns().iterator() );
		message.append( "])" );
		return message.toString();
	}

	public String getReferencedEntityName() {
		return referencedEntityName;
	}

	public void setReferencedEntityName(String referencedEntityName) {
		this.referencedEntityName = referencedEntityName;
	}

	public String getKeyDefinition() {
		return keyDefinition;
	}

	public void setKeyDefinition(String keyDefinition) {
		this.keyDefinition = keyDefinition;
	}

	public void setOnDeleteAction(OnDeleteAction onDeleteAction) {
		this.onDeleteAction = onDeleteAction;
	}

	public OnDeleteAction getOnDeleteAction() {
		return onDeleteAction;
	}

	public boolean isPhysicalConstraint() {
		return referencedTable instanceof PhysicalTable
			&& getTable() instanceof PhysicalTable
			&& referencedTable.isPhysicalTable()
			&& getTable().isPhysicalTable()
			&& !referencedTable.hasDenormalizedTables();
	}

	/**
	 * Returns the referenced columns if the foreignkey does not refer to the primary key
	 */
	public List<Column> getReferencedColumns() {
		return referencedColumns;
	}

	/**
	 * Does this foreignkey reference the primary key of the reference table
	 */
	public boolean isReferenceToPrimaryKey() {
		return referencedColumns.isEmpty();
	}

	public void addReferencedColumns(List<Column> referencedColumns) {
		for ( var referencedColumn : referencedColumns ) {
//			if ( !referencedColumn.isFormula() ) {
				addReferencedColumn( referencedColumn );
//			}
		}
	}

	private void addReferencedColumn(Column column) {
		if ( !referencedColumns.contains( column ) ) {
			referencedColumns.add( column );
		}
	}

	public String toString() {
		if ( !isReferenceToPrimaryKey() ) {
			return getClass().getSimpleName()
					+ '(' + getTable().getName() + getColumns()
					+ " ref-columns:" + '(' + getReferencedColumns() + ") as " + getName() + ")";
		}
		else {
			return super.toString();
		}

	}

	@Internal
	public PersistentClass resolveReferencedClass(Metadata metadata) {
		final String referencedEntityName = getReferencedEntityName();
		if ( referencedEntityName == null ) {
			throw new MappingException( "An association from the table '" + getTable().getName() +
					"' does not specify the referenced entity" );
		}

		final var referencedEntity = metadata.getEntityBinding( referencedEntityName );
		if ( referencedEntity == null ) {
			throw new MappingException( "An association from the table '" + getTable().getName() +
					"' refers to an unmapped class '" + referencedEntityName + "'" );
		}

		return referencedEntity;
	}
}
