package edu.campus.approval;
import java.io.IOException;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
public final class StrictIntegerDeserializer extends JsonDeserializer<Integer> {
    @Override public Integer deserialize(JsonParser p,DeserializationContext context) throws IOException {
        if(p.currentToken()!=JsonToken.VALUE_NUMBER_INT) return (Integer)context.handleUnexpectedToken(Integer.class,p);
        return p.getIntValue();
    }
}
