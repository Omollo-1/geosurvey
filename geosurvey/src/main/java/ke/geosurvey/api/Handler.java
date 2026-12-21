package ke.geosurvey.api;

@FunctionalInterface
public interface Handler {

    Response handle(Request request) throws Exception;
}
