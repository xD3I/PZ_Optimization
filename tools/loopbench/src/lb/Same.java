package lb;
import java.lang.annotation.*;
/** Variants of one group must return the same value (lb.Check). */
@Retention(RetentionPolicy.RUNTIME) public @interface Same { String value(); }
