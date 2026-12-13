package org.hibernate.mapping;

import java.util.List;

import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.internal.util.collections.JoinedList;

/**
 * A mapping model object that represents a subclass in a
 * {@linkplain jakarta.persistence.InheritanceType#SINGLE_TABLE single table}
 * inheritance hierarchy.
 *
 * @author Gavin King
 */
public final class SingleTableSubclass extends Subclass {

	private List<Column> checkedColumns = List.of();

	public SingleTableSubclass(PersistentClass superclass, MetadataBuildingContext buildingContext) {
		super( superclass, buildingContext );
	}

	protected List<Property> getNonDuplicatedProperties() {
		return new JoinedList<>( getSuperclass().getUnjoinedProperties(), getUnjoinedProperties() );
	}

	/// The nullable columns that the check constraint of this subclass requires for its rows; later changes
	/// to the optionality of its properties, as by Bean Validation, do not change it.
	@Internal
	public List<Column> getCheckedColumns() {
		return checkedColumns;
	}

	@Internal
	public void setCheckedColumns(List<Column> checkedColumns) {
		this.checkedColumns = List.copyOf( checkedColumns );
	}

	public Object accept(PersistentClassVisitor mv) {
		return mv.accept( this );
	}

	public void validate(Metadata mapping) throws MappingException {
		if ( getDiscriminator() == null ) {
			throw new MappingException( "No discriminator defined by '" + getSuperclass().getEntityName()
					+ "' which is a root class in a 'SINGLE_TABLE' inheritance hierarchy"
			);
		}
		super.validate( mapping );
	}
}
