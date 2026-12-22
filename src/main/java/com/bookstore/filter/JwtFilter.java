package com.bookstore.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import jakarta.servlet.ServletException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;

import com.bookstore.exception.RevokedTokenException;
import com.bookstore.security.JwtAuthenticationResult;
import com.bookstore.security.JwtAuthenticationService;
import com.bookstore.security.Jwtutil;
import com.bookstore.security.TokenBlacklist;
import com.bookstore.security.UserPrincipal;
import com.bookstore.service.UserDetailsService;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtFilter extends OncePerRequestFilter {

 
    private final JwtAuthenticationService authenticationService;
    
    @Override
    protected void doFilterInternal(
        @NonNull HttpServletRequest request, 
        @NonNull HttpServletResponse response,
        @NonNull FilterChain filterChain
    )  throws ServletException, IOException{
            String authHeader = request.getHeader("Authorization");

            if(authHeader == null || !authHeader.startsWith("Bearer ")){
                filterChain.doFilter(request, response);
                return;
            }

            String token = authHeader.substring(7).trim();
            if(token.isEmpty()){
                filterChain.doFilter(request, response);
                return;
            }

            JwtAuthenticationResult result; 
            try{
                // Delegate authentication to shared service
                result  = authenticationService.authenticate(token);;
            }catch(RevokedTokenException ex){

                SecurityContextHolder.clearContext();

                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write("{\"error\": \"Token has been revoked\"}");
                return;
            }catch(BadCredentialsException | AccountStatusException ex){
                log.debug("JWT authentication unsuccessful: {}", ex.getMessage());
                SecurityContextHolder.clearContext();
                filterChain.doFilter(request, response);
                return;
            }

            // Establish the authenticated HTTP identity
            if(SecurityContextHolder.getContext().getAuthentication() == null){
                UserPrincipal principal = result.userPrincipal();

                UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        principal.getAuthorities()
                );
                authentication.setDetails(
                    new WebAuthenticationDetailsSource()
                    .buildDetails(request));
                
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authentication);
                SecurityContextHolder.setContext(context);
            }
            filterChain.doFilter(request, response);


        }
    



}