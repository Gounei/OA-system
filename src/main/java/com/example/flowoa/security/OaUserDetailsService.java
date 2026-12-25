package com.example.flowoa.security;

import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.EmployeeRepository;

@Service
public class OaUserDetailsService implements UserDetailsService {

    private final EmployeeRepository employeeRepository;

    public OaUserDetailsService(EmployeeRepository employeeRepository) {
        this.employeeRepository = employeeRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        Employee employee = employeeRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("账号或密码错误"));
        return new OaUserDetails(
                employee.getId(),
                employee.getUsername(),
                employee.getPasswordHash(),
                employee.getFullName(),
                employee.getRole(),
                employee.getDepartment() == null ? "" : employee.getDepartment().getName(),
                employee.isEnabled());
    }
}
