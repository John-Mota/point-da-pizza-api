package br.com.pointdapizza.pedido.resource;

import br.com.pointdapizza.pedido.dto.request.PedidoNovoRequestDto;
import br.com.pointdapizza.pedido.dto.response.PedidoCriadoResponseDto;
import br.com.pointdapizza.pedido.dto.response.PedidoResponseDto;
import br.com.pointdapizza.pedido.exception.PedidoException;
import br.com.pointdapizza.pedido.service.PedidoService;
import io.smallrye.jwt.auth.principal.JWTParser;
import io.smallrye.jwt.auth.principal.ParseException;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;

@Path("/api")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PedidoResource {

    @Inject
    PedidoService pedidoService;

    @Inject
    JWTParser jwtParser;

    @ConfigProperty(name = "pointdapizza.jwt.secret")
    String jwtSecret;

    @POST
    @Path("/pedidos")
    public Response criarPedido(
        @HeaderParam("Idempotency-Key") String idempotencyKey,
        @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization,
        @Valid PedidoNovoRequestDto request
    ) {
        UUID usuarioId = extrairUsuarioIdOpcional(authorization);
        PedidoCriadoResponseDto pedidoCriado = pedidoService.criarPedido(idempotencyKey, request, usuarioId);
        return Response.status(Response.Status.CREATED).entity(pedidoCriado).build();
    }

    @GET
    @Path("/pedidos")
    public List<PedidoResponseDto> listarPedidosDoUsuario(
        @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization
    ) {
        UUID usuarioId = extrairUsuarioIdObrigatorio(authorization);
        return pedidoService.listarPedidosDoUsuario(usuarioId);
    }

    @GET
    @Path("/admin/pedidos")
    public List<PedidoResponseDto> listarTodosPedidosAdmin(
        @HeaderParam(HttpHeaders.AUTHORIZATION) String authorization,
        @QueryParam("data") String dataParam,
        @QueryParam("status") String statusParam
    ) {
        UUID adminId = extrairUsuarioIdObrigatorio(authorization);
        LocalDate dataFiltro = parseDataOpcional(dataParam, "data");
        return pedidoService.listarTodosPedidosAdmin(adminId, dataFiltro, statusParam);
    }

    private UUID extrairUsuarioIdObrigatorio(String authorization) {
        UUID usuarioId = extrairUsuarioIdOpcional(authorization);
        if (usuarioId == null) {
            throw PedidoException.naoAutorizado("Token de autenticação ausente ou inválido.");
        }
        return usuarioId;
    }

    private LocalDate parseDataOpcional(String valor, String nomeCampo) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(valor.trim());
        } catch (DateTimeParseException e) {
            throw PedidoException.campoInvalido(
                "O parâmetro '" + nomeCampo + "' deve estar no formato YYYY-MM-DD.",
                nomeCampo,
                "Informe uma data válida no formato YYYY-MM-DD."
            );
        }
    }

    private UUID extrairUsuarioIdOpcional(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = authorization.substring(7).trim();
        if (token.isEmpty()) {
            return null;
        }
        try {
            JsonWebToken jwt = jwtParser.verify(token, jwtSecret);
            String subject = jwt.getSubject();
            return subject != null ? UUID.fromString(subject) : null;
        } catch (ParseException | IllegalArgumentException e) {
            return null;
        }
    }
}
