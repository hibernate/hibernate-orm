package org.hibernate.mapping;

import java.util.function.Supplier;

import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.transform.internal.ListIndexTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformerFactory;
import org.hibernate.resource.beans.spi.ManagedBean;
import org.hibernate.type.CollectionType;
import org.hibernate.type.ListType;
import org.hibernate.usertype.UserCollectionType;

/**
 * A mapping model object representing a collection of type {@link java.util.List}.
 * A list mapping has a primary key consisting of the key columns + index column.
 *
 * @author Gavin King
 */
public non-sealed class List extends IndexedCollection {

	private int baseIndex;

	/**
	 * hbm.xml binding
	 */
	public List(MetadataBuildingContext buildingContext, PersistentClass owner) {
		super( buildingContext, owner );
	}

	/**
	 * annotation binding
	 */
	public List(Supplier<ManagedBean<? extends UserCollectionType>> customTypeBeanResolver, PersistentClass owner, MetadataBuildingContext buildingContext) {
		super( customTypeBeanResolver, owner, buildingContext );
	}

	protected List(List original) {
		super( original );
		this.baseIndex = original.baseIndex;
	}

	@Override
	public List copy() {
		return new List( this );
	}

	public boolean isList() {
		return true;
	}

	public CollectionType getDefaultCollectionType() {
		return new ListType( getRole(), getReferencedPropertyName() );
	}

	public Object accept(ValueVisitor visitor) {
		return visitor.accept(this);
	}

	public int getBaseIndex() {
		return baseIndex;
	}

	public void setBaseIndex(int baseIndex) {
		this.baseIndex = baseIndex;
		if ( getIndex() != null ) {
			applyIndexBase();
		}
	}

	@Override
	public void setIndex(Value index) {
		super.setIndex( index );
		if ( baseIndex != 0 ) {
			applyIndexBase();
		}
	}

	private void applyIndexBase() {
		if ( getIndex().getSelectables().get( 0 ) instanceof Column column ) {
			if ( baseIndex != 0 ) {
				column.setValueTransformerFactory( new IndexTransformerFactory( baseIndex ) );
			}
			else if ( column.getValueTransformerFactory() instanceof IndexTransformerFactory ) {
				column.setValueTransformerFactory( null );
			}
		}
	}

	private record IndexTransformerFactory(int base) implements ColumnValueTransformerFactory {
		@Override
		public ListIndexTransformer forSessionFactory(SessionFactoryImplementor factory) {
			final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class );
			return new ListIndexTransformer( base, type );
		}
	}
}
