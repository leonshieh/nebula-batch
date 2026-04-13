
"""
生成作业关系调度的mock数据
- 生成4个工程内部作业关系调度文件，每个1000条数据（包含时间字段）
- 生成1个工程间作业关系调度文件，1000条数据
- 生成工程mock表（子系统名称就是工程名称）
- 生成文件节点和文件-作业关系边
- 使用标准csv库避免pandas性能问题
"""

import os
import random
import csv
from datetime import datetime, timedelta

# 配置
OUTPUT_DIR = 'data'
ENGINEERS = ['ENGINEER_A', 'ENGINEER_B', 'ENGINEER_C', 'ENGINEER_D']
ENGINEER_JOBS_COUNT = 1000  # 每个工程的作业数量
CROSS_ENGINEER_JOBS_COUNT = 1000  # 工程间作业关系数量
MAX_CHAIN_LENGTH = 4  # 最大链路长度
FILES_PER_JOB = 2  # 每个作业平均文件数量

# 作业类型
JOB_TYPES = ['cd', 'exp', 'proc', 'load', 'transform']

# 业务域
BUSINESS_DOMAINS = [
    'IFM_AA', 'IFM_AE', 'IFM_P02', 'IFM_P03', 'IFM_P05',
    'PRF_ACCT', 'PRF_ACD', 'PRF_ALL', 'PRF_APPL', 'PRF_APPT',
    'PRF_BDHA', 'PRF_BDH', 'PRF_C1', 'PRF_CCBS', 'PRF_CMNTY',
    'PRF_CMPGN', 'PRF_CONF', 'PRF_COPR', 'PRF_CS', 'PRF_CUST',
    'PRF_CUS', 'PRF_DBOC', 'PRF_DCCS', 'PRF_DCCY', 'PRF_DESK'
]

# 后缀
SUFFIXES = ['CD', 'EXP', 'PROC', 'LOAD', 'TRANSFORM']

# 应用系统
APPLICATION_SYSTEMS = ['应用系统A', '应用系统B', '应用系统C', '应用系统D']

# 文件类型
FILE_TYPES = ['csv', 'txt', 'dat', 'xml', 'json']


def generate_job_name(engineer, job_type, domain, index):
    """生成合适长度的作业名称"""
    suffix = SUFFIXES[JOB_TYPES.index(job_type)] if job_type in JOB_TYPES else 'CD'
    eng_suffix = engineer.split('_')[-1]
    # 确保作业名称长度在合理范围内
    return f"job_{eng_suffix}_{job_type}_{domain}_{index}"


def generate_file_name(upstream_job, downstream_job):
    """生成文件名称"""
    upstream_file = f"f_{upstream_job.split('_')[-2]}_{random.randint(1000, 9999)}.csv"
    downstream_file = f"f_{downstream_job.split('_')[-2]}_d_{random.randint(1000, 9999)}.csv"
    return upstream_file, downstream_file


def generate_random_time(base_date, min_hours=0, max_hours=72):
    """生成随机时间"""
    hours = random.randint(min_hours, max_hours)
    return (base_date + timedelta(hours=hours)).strftime('%Y-%m-%d %H:%M:%S')


def generate_internal_engineering_jobs(engineer, count):
    """生成工程内部作业关系（包含时间字段）"""
    jobs = []
    job_index = 1
    step_index = 1
    base_date = datetime(2026, 4, 1, 0, 0, 0)
    
    # 生成基础作业（无依赖）
    base_jobs = []
    base_jobs_count = min(100, count // 4)
    for i in range(base_jobs_count):
        if step_index > count:
            break
        job_name = generate_job_name(engineer, 'exp', random.choice(BUSINESS_DOMAINS), i+1)
        base_jobs.append(job_name)
        
        # 少量基础作业设置auto_start_time（5%）
        auto_start_time = ''
        if random.random() < 0.05:
            auto_start_time = generate_random_time(base_date, 0, 24)
        
        # 少量基础作业设置latest_start_time和latest_end_time（5%）
        latest_start_time = ''
        latest_end_time = ''
        if random.random() < 0.05:
            latest_start_time = generate_random_time(base_date, 24, 48)
            latest_end_time = generate_random_time(base_date, 48, 72)
        
        jobs.append([step_index, engineer, job_name, '', auto_start_time, latest_start_time, latest_end_time])
        step_index += 1
        job_index += 1
    
    # 生成依赖作业
    while step_index <= count:
        # 选择随机的上游作业
        upstream_count = random.randint(1, 2)
        upstream_jobs = random.sample(base_jobs, min(upstream_count, len(base_jobs)))
        
        # 生成当前作业
        job_type = random.choice(JOB_TYPES)
        domain = random.choice(BUSINESS_DOMAINS)
        job_name = generate_job_name(engineer, job_type, domain, job_index)
        
        # 添加到作业列表
        upstream_job = random.choice(upstream_jobs)
        
        # 依赖作业不应有auto_start_time
        auto_start_time = ''
        
        # 少量依赖作业设置latest_start_time和latest_end_time（5%）
        latest_start_time = ''
        latest_end_time = ''
        if random.random() < 0.05:
            latest_start_time = generate_random_time(base_date, 24, 48)
            latest_end_time = generate_random_time(base_date, 48, 72)
        
        jobs.append([step_index, engineer, job_name, upstream_job, auto_start_time, latest_start_time, latest_end_time])
        step_index += 1
        
        # 将当前作业添加到基础作业列表
        if len(base_jobs) < 500:
            base_jobs.append(job_name)
        
        job_index += 1
    
    return jobs


def generate_cross_engineering_jobs(engineers, count):
    """生成工程间作业关系"""
    jobs = []
    step_index = 1
    
    # 为每个工程生成一些作业作为上游
    upstream_jobs = {}
    for engineer in engineers:
        upstream_jobs[engineer] = []
        for i in range(200):
            job_name = generate_job_name(engineer, 'exp', random.choice(BUSINESS_DOMAINS), i+1)
            upstream_jobs[engineer].append(job_name)
    
    # 生成工程间依赖关系
    for i in range(count):
        upstream_engineer = random.choice(engineers)
        downstream_engineer = random.choice([e for e in engineers if e != upstream_engineer])
        
        upstream_job = random.choice(upstream_jobs[upstream_engineer])
        
        job_type = random.choice(JOB_TYPES)
        domain = random.choice(BUSINESS_DOMAINS)
        downstream_job = generate_job_name(downstream_engineer, job_type, domain, i+1)
        
        dependency_type = 'EXTERNAL'
        
        upstream_file = ''
        received_file = ''
        if random.random() < 0.7:
            upstream_file, received_file = generate_file_name(upstream_job, downstream_job)
        
        jobs.append([step_index, upstream_engineer, downstream_engineer, upstream_job, downstream_job, dependency_type, upstream_file, received_file])
        step_index += 1
    
    return jobs


def generate_projects(engineers):
    """生成工程mock表（子系统名称就是工程名称）"""
    projects = []
    for i, engineer in enumerate(engineers):
        project_name = engineer  # 子系统名称就是工程名称
        application_system = APPLICATION_SYSTEMS[i]
        projects.append([project_name, application_system])
    return projects


def generate_file_path(file_name, project_name, job_name):
    """生成文件路径（格式：文件名-子系统名称-批量作业名称）"""
    return f"{file_name}-{project_name}-{job_name}"


def generate_file_name_for_job(job_name, project_name, file_index):
    """为作业生成文件名称"""
    job_suffix = job_name.split('_')[-1] if '_' in job_name else '1'
    file_types = ['csv', 'txt', 'dat', 'xml']
    file_type = random.choice(file_types)
    return f"data_{job_suffix}_{file_index}.{file_type}"


def generate_files_and_edges(engineers, jobs_per_engineer):
    """生成文件节点和文件-作业关系边"""
    files = []
    file_index = 1
    
    for engineer in engineers:
        # 为每个工程的每个作业生成文件
        for job_idx in range(1, jobs_per_engineer + 1):
            job_name = generate_job_name(engineer, random.choice(JOB_TYPES), random.choice(BUSINESS_DOMAINS), job_idx)
            
            # 每个作业生成 1-3 个文件
            num_files = random.randint(1, 3)
            for f_idx in range(num_files):
                file_name = generate_file_name_for_job(job_name, engineer, file_index)
                file_type = file_name.split('.')[-1] if '.' in file_name else 'csv'
                
                # 随机决定是输入文件还是输出文件
                direction = 'input' if random.random() < 0.5 else 'output'
                
                # 新格式: 文件名, 子系统(工程名), 输入或输出, 作业节点名称
                files.append([file_name, engineer, direction, job_name])
                
                file_index += 1
    
    return files


def write_csv_file(file_path, headers, data):
    """写入CSV文件（使用标准csv库）"""
    os.makedirs(os.path.dirname(file_path), exist_ok=True)
    with open(file_path, 'w', newline='', encoding='utf-8') as f:
        writer = csv.writer(f)
        writer.writerow(headers)
        writer.writerows(data)
    print(f"生成文件: {file_path}, 数据量: {len(data)}")


def main():
    """主函数"""
    # 生成工程内部作业关系
    all_jobs = []
    for engineer in ENGINEERS:
        data = generate_internal_engineering_jobs(engineer, ENGINEER_JOBS_COUNT)
        headers = ['操作步骤序号', '子系统名称', '作业名称', '依赖作业', 'auto_start_time', 'latest_start_time', 'latest_end_time']
        file_path = os.path.join(OUTPUT_DIR, 'internal_jobs', f'{engineer}_internal_jobs.csv')
        write_csv_file(file_path, headers, data)
        all_jobs.extend([row[2] for row in data])
    
    # 生成工程间作业关系
    data = generate_cross_engineering_jobs(ENGINEERS, CROSS_ENGINEER_JOBS_COUNT)
    headers = ['操作步骤序号', '上游工程', '下游工程', '上游作业名称', '本作业名称', '依赖类型', '上游发送的文件名称', '本系统接收的文件名称']
    file_path = os.path.join(OUTPUT_DIR, 'cross_jobs', 'cross_engineer_jobs.csv')
    write_csv_file(file_path, headers, data)
    
    # 生成工程mock表
    data = generate_projects(ENGINEERS)
    headers = ['project_name', 'application_system']
    file_path = os.path.join(OUTPUT_DIR, 'projects', 'projects.csv')
    write_csv_file(file_path, headers, data)
    
    # 生成文件节点和文件-作业关系边
    files = generate_files_and_edges(ENGINEERS, ENGINEER_JOBS_COUNT)
    # 新格式: 文件名, 子系统(工程名), 输入或输出, 作业节点名称
    write_csv_file(os.path.join(OUTPUT_DIR, 'files', 'files.csv'), ['file_name', 'project_name', 'direction', 'job_name'], files)
    
    print("\n所有文件生成完成！")


if __name__ == '__main__':
    main()

