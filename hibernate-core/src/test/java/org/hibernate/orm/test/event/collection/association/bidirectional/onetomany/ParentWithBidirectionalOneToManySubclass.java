package org.hibernate.orm.test.event.collection.association.bidirectional.onetomany;



/**
 *
 * @author Gail Badner
  * @author Steve Ebersole
 */
public class ParentWithBidirectionalOneToManySubclass extends ParentWithBidirectionalOneToMany {
	public ParentWithBidirectionalOneToManySubclass() {
	}

	public ParentWithBidirectionalOneToManySubclass(String name) {
		super( name );
	}

}
