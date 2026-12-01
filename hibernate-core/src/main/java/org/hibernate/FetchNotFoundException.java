package org.hibernate;

import jakarta.persistence.EntityNotFoundException;

/**
 * Exception for {@link org.hibernate.annotations.NotFoundAction#EXCEPTION}.
 *
 * @see org.hibernate.annotations.NotFound
 *
 * @author Steve Ebersole
 */
public class FetchNotFoundException extends EntityNotFoundException {
	private final String entityName;
	private final Object identifier;

	public FetchNotFoundException(String entityName, Object identifier) {
		super( "Entity '" + entityName
				+ "' with identifier value '" + identifier + "' does not exist" );
		this.entityName = entityName;
		this.identifier = identifier;
	}

	/**
	 * Constructs an exception identifying the association with the missing target.
	 */
	@Internal
	public FetchNotFoundException(String entityName, Object identifier, String associationRole) {
		super( "Association '" + associationRole + "' references entity '" + entityName
				+ "' with identifier '" + identifier + "', but no matching row was found" );
		this.entityName = entityName;
		this.identifier = identifier;
	}

	public String getEntityName() {
		return entityName;
	}

	public Object getIdentifier() {
		return identifier;
	}
}
